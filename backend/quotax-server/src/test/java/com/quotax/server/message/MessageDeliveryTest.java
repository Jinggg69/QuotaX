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
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

@EnabledIfEnvironmentVariable(named = "QUOTAX_TEST_DB_PASSWORD", matches = ".+")
@SpringBootTest(properties = {
        "spring.datasource.username=quotax_test", "spring.datasource.password=${QUOTAX_TEST_DB_PASSWORD}",
        "quotax.operator.username=operator", "quotax.operator.password=test-only", "quotax.provider.type=mock",
        "quotax.rate-limit.enabled=false", "quotax.recovery.enabled=false", "quotax.cost-budget.scan-enabled=false",
        "quotax.billing.enabled=false", "quotax.reconciliation.enabled=false",
        "quotax.messages.enabled=true", "quotax.messages.transport=local", "quotax.messages.webhook-token=test-only"
})
class MessageDeliveryTest {
    private static final String DB = "quotax_test_" + UUID.randomUUID().toString().replace("-", "");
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
    @Autowired MessageTransport transport;
    @Autowired ObjectMapper json;
    @MockitoBean MessageWorker worker;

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
    private String status() {
        return jdbc.queryForObject("SELECT status FROM message_outbox WHERE id=?", String.class, id);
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
        assertThat(status()).isEqualTo("SENT");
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
        assertThat(status()).isEqualTo("PUBLISHED");
        advance();
        var next = queue.claim();
        consumer.consume(id, old.claimId());
        assertThat(requests).isEmpty();
        mapper.published(next, MessageConstants.LEASE_SECONDS);
        consumer.consume(id, next.claimId());
        assertThat(status()).isEqualTo("SENT");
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
            await().atMost(Duration.ofSeconds(30)).until(() -> "SENT".equals(status()));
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
        assertThat(status()).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT last_error FROM message_outbox", String.class)).isEqualTo("HTTP_302");
        assertThat(queue.claim()).isNull();
        advance();
        response = 200;
        dispatcher.dispatch();
        assertThat(status()).isEqualTo("SENT");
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
        assertThat(status()).isEqualTo("FAILED");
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
        assertThat(status()).isEqualTo("PUBLISHING");
        assertThat(replacement.claimId()).isNotEqualTo(current.claimId());
        for (int i = replacement.attempts(); i <= MessageConstants.MAX_ATTEMPTS; i++) {
            advance();
            queue.claim();
        }
        assertThat(status()).isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("SELECT last_error FROM message_outbox", String.class)).isEqualTo("LEASE_EXPIRED");
        assertThat(requests).isEmpty();
    }
}
