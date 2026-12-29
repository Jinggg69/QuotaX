package com.quotax.server.message;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quotax.common.MessageConstants;
import com.quotax.common.MessageConstants.Event;
import com.quotax.common.MessageConstants.Status;
import com.quotax.pojo.vo.MessageDayVO;
import com.quotax.pojo.vo.MessageFailureVO;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named = "QUOTAX_TEST_DB_PASSWORD", matches = ".+")
@AutoConfigureMockMvc
@SpringBootTest(properties = {
        "spring.datasource.username=quotax_test", "spring.datasource.password=${QUOTAX_TEST_DB_PASSWORD}",
        "quotax.operator.username=operator", "quotax.operator.password=test-only", "quotax.provider.type=mock",
        "quotax.rate-limit.enabled=false", "quotax.recovery.enabled=false", "quotax.cost-budget.scan-enabled=false",
        "quotax.billing.enabled=false", "quotax.reconciliation.enabled=false",
        "quotax.messages.enabled=true", "quotax.messages.transport=local", "quotax.messages.webhook-token=test-only"
})
class MessageDeliveryTest {
    private static final String DB = "quotax_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final String API = "/admin/v1/messages";
    private static final List<JsonNode> requests = new CopyOnWriteArrayList<>();
    private static HttpServer receiver;
    private static volatile int response;
    private final String id = UUID.randomUUID().toString();
    @Autowired JdbcTemplate jdbc;
    @Autowired MessageOutbox outbox;
    @Autowired TransactionTemplate transactions;
    @Autowired MessageConsumer consumer;
    @Autowired MessageMapper mapper;
    @Autowired MessageQueue queue;
    @Autowired MessageAdminService admin;
    @Autowired MessageTransport transport;
    @Autowired ObjectMapper json;
    @Autowired MockMvc mvc;
    @MockitoBean MessageWorker worker;
    private final MockHttpSession session = new MockHttpSession();

    // 独立数据库和回环接收端模拟可控的外部响应，测试不会向真实渠道发送通知。
    @DynamicPropertySource
    static void setup(DynamicPropertyRegistry registry) throws IOException {
        int port = Integer.parseInt(System.getenv().getOrDefault("QUOTAX_TEST_DB_PORT", "3306"));
        registry.add("spring.datasource.url", () -> "jdbc:mysql://127.0.0.1:" + port + "/" + DB
                + "?createDatabaseIfNotExist=true&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true");
        var json = new ObjectMapper();
        receiver = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        receiver.createContext("/hook", exchange -> {
            try (exchange) {
                var body = json.readTree(exchange.getRequestBody());
                var headers = exchange.getRequestHeaders();
                if (body.path("id").asText().equals(headers.getFirst("Idempotency-Key"))
                        && "Bearer test-only".equals(headers.getFirst("Authorization"))) requests.add(body);
                if (response == 302) exchange.getResponseHeaders().set("Location", "/hook");
                exchange.sendResponseHeaders(response, -1);
            }
        });
        receiver.start();
        registry.add("quotax.messages.webhook-url", () -> "http://127.0.0.1:" + receiver.getAddress().getPort() + "/hook");
    }

    // 关闭接收端，检查库名后清理本组临时库。
    @AfterAll
    static void cleanup(@Autowired JdbcTemplate jdbc) {
        receiver.stop(0);
        assertThat(jdbc.queryForObject("SELECT DATABASE()", String.class)).isEqualTo(DB);
        jdbc.execute("DROP DATABASE " + DB);
    }

    // 准备一条带运营信息的小额预警，提交事务后允许后台线程领取。
    @BeforeEach
    void seed() {
        requests.clear();
        response = 204;
        jdbc.update("DELETE FROM message_outbox");
        jdbc.update("DELETE FROM cost_alert");
        jdbc.update("DELETE FROM cost_budget WHERE version>0");
        jdbc.update("INSERT INTO cost_budget VALUES (1,'2026-12-01',0.00001,80,true,'private-operator',NOW(),NULL)");
        transactions.executeWithoutResult(tx -> {
            jdbc.update("""
                    INSERT INTO cost_alert (id,cost_day,budget_version,basis,alert_level,threshold_percent,
                        amount,triggered_at,acknowledged_by,acknowledged_at)
                    VALUES (?,'2026-12-01',1,'ESTIMATED','WARNING',80,0.000008,NOW(),'private-operator',NOW())
                    """, id);
            outbox.enqueue(Event.COST_ALERT, id);
        });
    }

    // 模拟重试等待或领取有效期结束，无需测试线程实际等待。
    private void advance() {
        jdbc.update("UPDATE message_outbox SET due_at=NOW(6)-INTERVAL 1 SECOND WHERE id=?", id);
    }

    // 读取单条消息的持久化状态。
    private String deliveryStatus() {
        return jdbc.queryForObject("SELECT status FROM message_outbox WHERE id=?", String.class, id);
    }

    // 使用管理台真实会话和 CSRF 校验登录或发起重试。
    private ResultActions submit(String path, String body) throws Exception {
        var csrf = json.readTree(mvc.perform(get("/admin/v1/session/csrf").session(session))
                .andReturn().getResponse().getContentAsByteArray());
        var request = post(path).session(session).header(csrf.get("headerName").asText(), csrf.get("token").asText());
        if (body == null) request.param("username", "operator").param("password", "test-only");
        else request.contentType("application/json").content(body);
        return mvc.perform(request);
    }

    // 校验运营权限、筛选、分页及敏感数据隔离，只有当前失败轮次可重试。
    @Test
    void operatorRetry() throws Exception {
        var path = API + "/" + id + "/retry";
        String body = "{\"retryCount\":0}";
        mvc.perform(get(API)).andExpect(status().isUnauthorized());
        submit("/admin/v1/session/login", null).andExpect(status().isNoContent());
        mvc.perform(post(path).session(session)).andExpect(status().isForbidden());
        mvc.perform(get(API + "?page=0").session(session)).andExpect(status().isBadRequest());
        mvc.perform(get(API + "?status=INVALID").session(session)).andExpect(status().isBadRequest());
        mvc.perform(get(API + "?appId=unknown").session(session)).andExpect(status().isNotFound());
        submit(API + "/" + UUID.randomUUID() + "/retry", body).andExpect(status().isNotFound());
        submit(path, body).andExpect(status().isConflict());
        for (String invalid : List.of("{}", "{\"retryCount\":-1}", "{\"retryCount\":0.5}", "{\"retryCount\":\"0\"}")) {
            submit(path, invalid).andExpect(status().isBadRequest());
        }
        var claim = queue.claim();
        var result = mvc.perform(get(API).session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true)).andExpect(jsonPath("$.transport").value("local"))
                .andExpect(jsonPath("$.records[0].id").value(id))
                .andExpect(jsonPath("$.records[0].status").value("PUBLISHING"))
                .andExpect(jsonPath("$.records[0].nextAttemptAt").doesNotExist()).andReturn();
        assertThat(result.getResponse().getContentAsString())
                .doesNotContain(claim.claimId(), "test-only", "private-operator", "127.0.0.1");
        jdbc.update("""
                UPDATE message_outbox SET status='FAILED',attempts=5,claim_id=NULL,due_at=NULL,last_error='HTTP_503'
                """);
        mvc.perform(get(API + "?status=FAILED").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.failed").value(1)).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.records[0].lastError").value("HTTP_503"));
        mvc.perform(get(API + "?status=SENT").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.failed").value(1)).andExpect(jsonPath("$.total").value(0));
        var alert = jdbc.queryForMap("SELECT * FROM cost_alert");
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var one = pool.submit(() -> submit(path, body).andReturn().getResponse().getStatus());
            var two = pool.submit(() -> submit(path, body).andReturn().getResponse().getStatus());
            assertThat(List.of(one.get(), two.get())).containsExactlyInAnyOrder(204, 409);
        }
        mvc.perform(get(API).session(session)).andExpect(jsonPath("$.records[0].attempts").value(0))
                .andExpect(jsonPath("$.records[0].status").value("PENDING"))
                .andExpect(jsonPath("$.records[0].nextAttemptAt").isNotEmpty())
                .andExpect(jsonPath("$.records[0].retriedBy").value("operator"))
                .andExpect(jsonPath("$.records[0].retriedAt").isNotEmpty())
                .andExpect(jsonPath("$.records[0].retryCount").value(1));
        jdbc.update("UPDATE message_outbox SET status='FAILED', attempts=5, due_at=NULL");
        submit(path, body).andExpect(status().isConflict());
        submit(path, "{\"retryCount\":1}").andExpect(status().isNoContent());
        assertThat(requests).isEmpty();
        new MessageWorker(queue, transport).dispatch();
        assertThat(requests).hasSize(1);
        assertThat(deliveryStatus()).isEqualTo("SENT");
        submit(path, "{\"retryCount\":2}").andExpect(status().isConflict());
        assertThat(jdbc.queryForMap("SELECT * FROM cost_alert")).isEqualTo(alert);
    }

    // 验证监控权限、空日期、失败归类和重试后原入队日的状态变化。
    @Test
    void monitor() throws Exception {
        var path = API + "/monitor";
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(API + "/failed-count")).andExpect(status().isUnauthorized());
        submit("/admin/v1/session/login", null).andExpect(status().isNoContent());
        mvc.perform(get(path + "?days=8").session(session)).andExpect(status().isBadRequest());
        mvc.perform(get(path + "?appId=missing").session(session)).andExpect(status().isNotFound());
        jdbc.update("""
                UPDATE message_outbox SET status='FAILED', due_at=NULL, last_error='HTTP_503',
                    created_at=DATE(NOW()+INTERVAL 8 HOUR)-INTERVAL 6 DAY-INTERVAL 8 HOUR
                """);
        jdbc.update("""
                INSERT INTO message_outbox(id,event_type,status,due_at,last_error,created_at)
                VALUES (UUID(),'COST_ALERT','SENT',NULL,NULL,DATE(NOW()+INTERVAL 8 HOUR)-INTERVAL 6 DAY
                        -INTERVAL 8 HOUR-INTERVAL 1 MICROSECOND),
                       (UUID(),'COST_ALERT','FAILED',NULL,'HTTP_503',NOW()-INTERVAL 32 DAY),
                       (UUID(),'COST_ALERT','FAILED',NULL,'private-error',NOW())
                """);
        var before = jdbc.queryForList("SELECT * FROM message_outbox ORDER BY id");
        var result = mvc.perform(get(path).session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true)).andExpect(jsonPath("$.transport").value("local"))
                .andExpect(jsonPath("$.backlog.oldestAt").doesNotExist())
                .andExpect(jsonPath("$.trend.length()").value(7))
                .andExpect(jsonPath("$.trend[0].failed").value(1))
                .andExpect(jsonPath("$.trend[1].failed").value(0))
                .andExpect(jsonPath("$.trend[6].failed").value(1))
                .andExpect(jsonPath("$.failures[0].code").value("HTTP_503"))
                .andExpect(jsonPath("$.failures[0].count").value(2))
                .andExpect(jsonPath("$.failures[1].code").value("UNKNOWN")).andReturn();
        assertThat(result.getResponse().getContentAsString())
                .doesNotContain("private-error", "private-operator", "127.0.0.1", id);
        mvc.perform(get(API + "/failed-count").session(session)).andExpect(content().string("3"));
        var month = admin.monitor(null, 30);
        assertThat(month.trend()).hasSize(30);
        assertThat(month.trend().get(22).sent()).isOne();
        assertThat(month.trend().get(23).failed()).isOne();
        assertThat(jdbc.queryForList("SELECT * FROM message_outbox ORDER BY id")).isEqualTo(before);
        submit(API + "/" + id + "/retry", "{\"retryCount\":0}").andExpect(status().isNoContent());
        var retried = admin.monitor(null, 7);
        assertThat(retried.trend().getFirst()).isEqualTo(new MessageDayVO(month.trend().get(23).date(), 0, 0, 1));
        assertThat(retried.failures()).containsExactly(new MessageFailureVO("HTTP_503", 1), new MessageFailureVO("UNKNOWN", 1));
        assertThat(retried.backlog().overdue()).isZero();
        new MessageWorker(queue, transport).dispatch();
        assertThat(admin.monitor(null, 7).trend().getFirst().sent()).isOne();
        assertThat(admin.failedCount()).isEqualTo(2);
    }

    // 区分正常等待、退避、派发超时和租约过期，超时列表与积压汇总口径一致。
    @Test
    void overdue() throws Exception {
        jdbc.update("""
                INSERT INTO message_outbox (id,event_type,status,claim_id,due_at,created_at,last_error)
                VALUES (UUID(),'COST_ALERT','PENDING',NULL,NOW()+INTERVAL 5 MINUTE,NOW()-INTERVAL 5 MINUTE,'TIMEOUT'),
                       (UUID(),'COST_ALERT','PENDING',NULL,NOW()-INTERVAL 2 MINUTE,NOW()-INTERVAL 31 DAY,NULL),
                       (UUID(),'COST_ALERT','PUBLISHING',UUID(),NOW()+INTERVAL 1 MINUTE,NOW(),NULL),
                       (UUID(),'COST_ALERT','PUBLISHED',UUID(),NOW()-INTERVAL 1 SECOND,NOW(),NULL),
                       (UUID(),'COST_ALERT','SENDING',UUID(),NOW()-INTERVAL 1 SECOND,NOW(),NULL)
                """);
        var report = admin.monitor(null, 7);
        assertThat(report.backlog().pending()).isEqualTo(3);
        assertThat(report.backlog().processing()).isEqualTo(3);
        assertThat(report.backlog().overdue()).isEqualTo(3);
        assertThat(report.backlog().oldestAt()).isBefore(report.asOf().minus(Duration.ofDays(30)));
        assertThat(report.failures()).isEmpty();
        assertThat(report.trend().stream().mapToLong(MessageDayVO::unfinished).sum()).isEqualTo(5);
        submit("/admin/v1/session/login", null).andExpect(status().isNoContent());
        mvc.perform(get(API + "?overdueOnly=true").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3)).andExpect(jsonPath("$.records.length()").value(3));
        assertThat(admin.list(Status.PENDING, null, 1, true).records()).singleElement()
                .satisfies(row -> assertThat(row.createdAt()).isEqualTo(report.backlog().oldestAt()));
    }

    // 预算版本决定所属应用，监控覆盖全部分页且不混入共享预算。
    @Test
    void applicationFilter() {
        String app = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO application(id, name) VALUES (?,?)", app, app);
        jdbc.update("INSERT INTO cost_budget VALUES (2,'2026-12-01',10,80,true,'ops',NOW(),?)", app);
        for (int i = 0; i < 21; i++) {
            String alert = UUID.randomUUID().toString();
            jdbc.update("""
                    INSERT INTO cost_alert (id,cost_day,budget_version,basis,alert_level,threshold_percent,amount,triggered_at)
                    VALUES (?,TIMESTAMPADD(DAY,?,'2026-12-01'),2,'ESTIMATED','LIMIT',100,12,NOW())
                    """, alert, i);
            transactions.executeWithoutResult(tx -> outbox.enqueue(Event.COST_ALERT, alert));
        }
        assertThat(admin.list(null, null, 1, false).total()).isEqualTo(22);
        var page = admin.list(Status.PENDING, app, 1, false);
        assertThat(page.total()).isEqualTo(21);
        assertThat(page.records()).hasSize(20).allMatch(m -> app.equals(m.appId()));
        var last = admin.list(Status.PENDING, app, 2, false);
        assertThat(last.records()).hasSize(1);
        assertThat(page.records()).doesNotContain(last.records().getFirst());
        jdbc.update("UPDATE message_outbox SET status='FAILED',due_at=NULL,last_error='NETWORK' WHERE id=?", id);
        var report = admin.monitor(app, 7);
        assertThat(report.backlog().pending()).isEqualTo(21);
        assertThat(report.trend().stream().mapToLong(MessageDayVO::unfinished).sum()).isEqualTo(21);
        assertThat(report.trend()).allMatch(day -> day.failed() == 0);
        assertThat(report.failures()).isEmpty();
        assertThat(admin.failedCount()).isOne();
    }

    // 多个实例争抢同一条消息，重复消费与旧回执均不能再次发送或回退状态。
    @Test
    void concurrentConsumption() throws Exception {
        assertThatThrownBy(() -> outbox.enqueue(Event.COST_ALERT, id)).isInstanceOf(IllegalTransactionStateException.class);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(queue::claim);
            var second = pool.submit(queue::claim);
            var a = first.get();
            var b = second.get();
            assertThat(a == null).isNotEqualTo(b == null);
            var claim = a == null ? b : a;
            var one = pool.submit(() -> consumer.consume(id, claim.claimId()));
            var two = pool.submit(() -> consumer.consume(id, claim.claimId()));
            one.get();
            two.get();
            consumer.consume(id, claim.claimId());
            mapper.published(claim, MessageConstants.LEASE_SECONDS);
            queue.fail(claim, Status.PUBLISHING, "PUBLISH_ERROR");
        }
        assertThat(deliveryStatus()).isEqualTo("SENT");
        assertThat(requests).singleElement().satisfies(body -> {
            assertThat(body.path("id").asText()).isEqualTo(id);
            assertThat(body.path("event").asText()).isEqualTo("COST_ALERT");
            assertThat(body.path("amountCny").asText()).isEqualTo("0.000008000000");
            assertThat(body.toString()).doesNotContain("private-operator", "test-only", "acknowledged", "resolution");
        });
        assertThat(queue.claim()).isNull();
    }

    // 发布回执先到时保留消费资格，超时重发后旧消息失效。
    @Test
    void publishReceiptAndLateConsumer() {
        var old = queue.claim();
        mapper.published(old, MessageConstants.LEASE_SECONDS);
        assertThat(deliveryStatus()).isEqualTo("PUBLISHED");
        advance();
        var next = queue.claim();
        consumer.consume(id, old.claimId());
        assertThat(requests).isEmpty();
        mapper.published(next, MessageConstants.LEASE_SECONDS);
        consumer.consume(id, next.claimId());
        assertThat(deliveryStatus()).isEqualTo("SENT");
        assertThat(requests).hasSize(1);
    }

    // 使用独立的本机 RocketMQ 代理验证实际发布、订阅、去重及 Webhook 回执。
    @Test
    @EnabledIfEnvironmentVariable(named = "QUOTAX_TEST_ROCKETMQ_PORT", matches = "[0-9]+")
    void rocketDelivery() throws Exception {
        var endpoint = "127.0.0.1:" + Integer.parseInt(System.getenv("QUOTAX_TEST_ROCKETMQ_PORT"));
        try (var rocket = new MessageTransportConfig().rocketTransport(consumer, mapper, queue, json, endpoint,
                "QuotaXTest", "QuotaXTestGroup", false, "", "")) {
            assertThat(rocket.ready()).isTrue();
            var claim = queue.claim();
            rocket.publish(claim);
            rocket.publish(claim);
            await().atMost(Duration.ofSeconds(30)).until(() -> "SENT".equals(deliveryStatus()));
            assertThat(requests).singleElement().satisfies(body -> assertThat(body.get("id").asText()).isEqualTo(id));
        }
    }

    // 重定向不跟随，失败按退避时间重试，成功后清空错误并沿用预警编号。
    @Test
    void retryAfterRejection() {
        response = 302;
        var dispatcher = new MessageWorker(queue, transport);
        dispatcher.dispatch();
        assertThat(requests).hasSize(1);
        assertThat(deliveryStatus()).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT last_error FROM message_outbox", String.class)).isEqualTo("HTTP_302");
        assertThat(queue.claim()).isNull();
        advance();
        response = 200;
        dispatcher.dispatch();
        assertThat(deliveryStatus()).isEqualTo("SENT");
        assertThat(requests).hasSize(2).allMatch(body -> id.equals(body.get("id").asText()));
        assertThat(jdbc.queryForObject("SELECT last_error FROM message_outbox", String.class)).isNull();
    }

    // 多次发送失败后停止重试，避免接收端长期故障造成无限请求。
    @Test
    void retriesAreBounded() {
        response = 503;
        for (int i = 1; i <= MessageConstants.MAX_ATTEMPTS; i++) {
            advance();
            var claim = queue.claim();
            assertThat(claim.attempts()).isEqualTo(i);
            consumer.consume(id, claim.claimId());
        }
        assertThat(deliveryStatus()).isEqualTo("FAILED");
        assertThat(queue.claim()).isNull();
        assertThat(requests).hasSize(MessageConstants.MAX_ATTEMPTS);
    }

    // 模拟发布、发送过程中崩溃，过期凭据不可再次领取或覆盖新结果。
    @Test
    void leaseRecovery() {
        var old = queue.claim();
        advance();
        consumer.consume(id, old.claimId());
        var current = queue.claim();
        queue.fail(old, Status.PUBLISHING, "PUBLISH_ERROR");
        assertThat(queue.begin(id, current.claimId())).isEqualTo(current);
        advance();
        var replacement = queue.claim();
        mapper.sent(current);
        assertThat(deliveryStatus()).isEqualTo("PUBLISHING");
        assertThat(replacement.claimId()).isNotEqualTo(current.claimId());
        for (int i = replacement.attempts(); i <= MessageConstants.MAX_ATTEMPTS; i++) {
            advance();
            queue.claim();
        }
        assertThat(deliveryStatus()).isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("SELECT last_error FROM message_outbox", String.class)).isEqualTo("LEASE_EXPIRED");
        assertThat(requests).isEmpty();
    }
}
