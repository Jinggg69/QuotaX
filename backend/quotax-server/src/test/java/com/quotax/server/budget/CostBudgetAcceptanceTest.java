package com.quotax.server.budget;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quotax.common.CostBudgetConstants.Basis;
import com.quotax.common.CostBudgetConstants.Level;
import com.quotax.common.QuotaConstants;
import com.quotax.pojo.dto.CostBudgetDTO;
import com.quotax.pojo.dto.ProviderBillDTO;
import com.quotax.pojo.dto.ProviderBillLineDTO;
import com.quotax.pojo.dto.ProviderBillReviewDTO;
import com.quotax.pojo.dto.ResolveCostAlertDTO;
import com.quotax.server.providerbilling.ProviderBillService;
import com.quotax.server.web.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named = "QUOTAX_TEST_DB_PASSWORD", matches = ".+")
@AutoConfigureMockMvc
@SpringBootTest(properties = {
        "spring.datasource.username=quotax_test", "spring.datasource.password=${QUOTAX_TEST_DB_PASSWORD}",
        "quotax.operator.username=operator", "quotax.operator.password=test-only", "quotax.provider.type=mock",
        "quotax.rate-limit.enabled=false", "quotax.recovery.enabled=false", "quotax.cost-budget.scan-enabled=false",
        "quotax.billing.enabled=false", "quotax.reconciliation.enabled=false", "quotax.messages.enabled=false"
})
class CostBudgetAcceptanceTest {
    private static final String DB = "quotax_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final String BASE = "/admin/v1/cost-budget";
    private static final String CONFIG = """
            {"version":1,"dailyCny":"1","warningPercent":80,"enabled":true}
            """;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired CostBudgetService budgets;
    @Autowired CostAlertService alerts;
    @Autowired ProviderBillService bills;
    @TestBean(enforceOverride = true) Clock billingClock;
    private final MockHttpSession session = new MockHttpSession();

    // 固定上海午夜后的第一分钟，测试估算与迟到的供应商费用分日归属。
    static Clock billingClock() {
        return Clock.fixed(Instant.parse("2026-12-25T16:01:00Z"), QuotaConstants.BOOKING_ZONE);
    }

    // 仅使用本机随机隔离库。
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        int port = Integer.parseInt(System.getenv().getOrDefault("QUOTAX_TEST_DB_PORT", "3306"));
        registry.add("spring.datasource.url", () -> "jdbc:mysql://127.0.0.1:" + port + "/" + DB
                + "?createDatabaseIfNotExist=true&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true");
    }

    // 携带运营会话及真实 CSRF 令牌发起写请求。
    private ResultActions submit(String path, String body) throws Exception {
        var csrf = json.readTree(mvc.perform(get("/admin/v1/session/csrf").session(session))
                .andReturn().getResponse().getContentAsByteArray());
        var request = post(path).session(session).header(csrf.get("headerName").asText(), csrf.get("token").asText());
        if (body == null) request.param("username", "operator").param("password", "test-only");
        else request.contentType("application/json").content(body);
        return mvc.perform(request);
    }

    // 从未配置状态创建首个版本，校验错误的数字与开关不会被静默转换。
    private void firstSetup() throws Exception {
        mvc.perform(get(BASE + "/history")).andExpect(status().isUnauthorized());
        mvc.perform(get(BASE + "/history").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.records.length()").value(0));
        String initial = """
                {"version":0,"dailyCny":"2","warningPercent":80,"enabled":true}
                """;
        for (String invalid : List.of(initial.replace("80", "100"), initial.replace("80", "80.9"),
                initial.replace(":0,", ":0.5,"), initial.replace("true", "1"),
                initial.replace("\"2\"", "2"), initial.replace("\"2\"", "\"0\""))) {
            submit(BASE, invalid).andExpect(status().isBadRequest());
        }
        assertThat(budgets.report(null, null).budget()).isNull();
        submit(BASE, initial).andExpect(status().isOk()).andExpect(jsonPath("$.budget.version").value(1))
                .andExpect(jsonPath("$.monitoringEnabled").value(true))
                .andExpect(jsonPath("$.autoScanEnabled").value(false))
                .andExpect(jsonPath("$.estimated.amountCny").doesNotExist());
        assertThat(alerts.unread()).isZero();
    }

    // 将首版预算移至昨天，同时构造今日、昨日、缺价、模拟和待核验记录。
    private void seed() {
        jdbc.update("UPDATE cost_budget SET effective_day='2026-12-25' WHERE version=1");
        jdbc.update("INSERT INTO application (id,name) VALUES ('budget','test')");
        jdbc.update("""
                INSERT INTO gateway_call (request_id,app_id,idempotency_key,route_code,request_fingerprint,
                    pricing_version,pricing_mode,reserved_points,charged_points,input_tokens,output_tokens,
                    provider_request_id,status,reserve_ledger_id,created_at,updated_at,provider_type,model_name)
                SELECT id,'budget',UUID(),'summary','digest','v1','TOKEN',500,291,129,81,UUID(),state_name,
                       UUID(),ts,ts,provider,'deepseek-flash' FROM (
                    SELECT 'today' id,'SETTLED' state_name,'2026-12-25 16:00:00' ts,'deepseek' provider
                    UNION ALL SELECT 'missing','SETTLED','2026-12-25 16:00:01','deepseek'
                    UNION ALL SELECT 'pending','PENDING_REVIEW','2026-12-25 16:00:02','deepseek'
                    UNION ALL SELECT 'mock','SETTLED','2026-12-25 16:00:03','mock'
                    UNION ALL SELECT 'prior','SETTLED','2026-12-25 15:59:59','deepseek'
                ) samples
                """);
        jdbc.update("INSERT INTO model_cost (request_id,amount) SELECT request_id,0.8 FROM gateway_call WHERE request_id!='missing'");
    }

    // 验证复核状态独立于阅读，原始触发金额和来源不随后续费用、应用名称或更正账单改变。
    private void verifyResolution(String warningId, LocalDate day) throws Exception {
        var path = BASE + "/alerts/" + warningId;
        jdbc.update("UPDATE application SET name = 'new-name' WHERE id='budget'");
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.thresholdCny").value("0.8"))
                .andExpect(jsonPath("$.overBudgetCny").value("0"))
                .andExpect(jsonPath("$.applications[0].displayName").value("test"))
                .andExpect(jsonPath("$.applications[0].calls").value(1))
                .andExpect(jsonPath("$.models[0].amountCny").value("0.8"))
                .andExpect(jsonPath("$.models[0].sharePercent").value("100.00"));
        mvc.perform(get(BASE + "/alerts?unresolvedOnly=true").session(session))
                .andExpect(jsonPath("$.unresolved").value(3)).andExpect(jsonPath("$.unread").value(2));
        var body = "{\"note\":\"已核查应用用量\"}";
        mvc.perform(post(path + "/resolve").session(session).contentType("application/json").content(body))
                .andExpect(status().isForbidden());
        submit(path + "/resolve", "{\"note\":\"   \"}").andExpect(status().isBadRequest());
        submit(path + "/resolve", "{\"note\":false}").andExpect(status().isBadRequest());
        submit(path + "/resolve", json.writeValueAsString(new ResolveCostAlertDTO("1".repeat(501))))
                .andExpect(status().isBadRequest());
        submit(path + "/resolve", body).andExpect(status().isOk())
                .andExpect(jsonPath("$.alert.resolvedBy").value("operator"))
                .andExpect(jsonPath("$.resolutionNote").value("已核查应用用量"));
        submit(path + "/resolve", body).andExpect(status().isOk());
        submit(path + "/resolve", body.replace("已核查", "修改")).andExpect(status().isConflict());
        submit(BASE + "/alerts/" + UUID.randomUUID() + "/resolve", body).andExpect(status().isNotFound());
        assertThat(alerts.alerts(false, true, 1, null).total()).isEqualTo(2);
        var confirmed = alerts.alerts(true, false, 1, null).records().stream()
                .filter(row -> row.basis() == Basis.CONFIRMED).findFirst().orElseThrow();
        bills.upload("operator", new ProviderBillDTO("deepseek", "CNY", day, 1,
                List.of(new ProviderBillLineDTO("deepseek-flash", "0.80", "129", "81"))));
        var original = alerts.detail(confirmed.id());
        assertThat(original.alert().billVersion()).isEqualTo(1);
        assertThat(original.applications()).isEmpty();
        assertThat(original.models().getFirst().amountCny()).isEqualTo("1.6");
        assertThat(original.models().getFirst().calls()).isNull();
        assertThat(alerts.unread()).isEqualTo(2);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var left = pool.submit(() -> resolveOnce(confirmed.id(), start, "left"));
            var right = pool.submit(() -> resolveOnce(confirmed.id(), start, "right"));
            start.countDown();
            assertThat(List.of(left.get(), right.get())).containsExactlyInAnyOrder(200, 409);
        }
        var winner = alerts.detail(confirmed.id()).alert();
        assertThat(winner.acknowledgedBy()).isEqualTo(winner.resolvedBy());
        assertThat(alerts.unread()).isOne();
        assertThat(alerts.alerts(false, true, 1, null).total()).isOne();
        assertThat(alerts.alerts(false, false, 1, null).total()).isEqualTo(3);
    }

    // 同时尝试关闭一条预警，只有首个写入可以成功。
    private int resolveOnce(String id, CountDownLatch start, String operator) throws InterruptedException {
        start.await();
        try {
            alerts.resolve(id, operator, new ResolveCostAlertDTO("已核查"));
            return 200;
        } catch (ApiException failure) {
            return failure.status().value();
        }
    }

    // 恢复预警时直接超支只触发一次，应用排行截断仍以全部费用计算占比。
    private void verifyRankedSources() {
        for (int n = 0; n < 10; n++) {
            String app = "extra-" + n;
            jdbc.update("INSERT INTO application (id,name) VALUES (?,?)", app, app);
            jdbc.update("""
                    INSERT INTO gateway_call (request_id,app_id,idempotency_key,route_code,request_fingerprint,
                        pricing_version,pricing_mode,reserved_points,charged_points,input_tokens,output_tokens,
                        provider_request_id,status,reserve_ledger_id,created_at,updated_at,provider_type,model_name)
                    SELECT ?, ?, UUID(), route_code, request_fingerprint, pricing_version, pricing_mode,
                        reserved_points, charged_points, input_tokens, output_tokens, UUID(), status, UUID(),
                        created_at, updated_at, provider_type, 'deepseek-pro' FROM gateway_call WHERE request_id='today'
                    """, app, app);
            jdbc.update("INSERT INTO model_cost (request_id, amount) VALUES (?, 0.1)", app);
        }
        var latest = budgets.save("operator", new CostBudgetDTO(3, "1.5", 80, true), null);
        assertThat(latest.estimated().remainingCny()).isEqualTo("-0.5");
        budgets.scan();
        var triggered = alerts.alerts(false, false, 1, null).records().stream()
                .filter(row -> row.budgetVersion() == 4).toList();
        assertThat(triggered).hasSize(1);
        var detail = alerts.detail(triggered.getFirst().id());
        assertThat(detail.alert().level()).isEqualTo(Level.LIMIT);
        assertThat(detail.overBudgetCny()).isEqualTo("0.5");
        assertThat(detail.applications()).hasSize(10);
        assertThat(detail.applications().getFirst().sharePercent()).isEqualTo("50.00");
        assertThat(detail.applications().getLast().key()).isEqualTo("extra-8");
        assertThat(detail.applications().getLast().sharePercent()).isEqualTo("5.00");
        assertThat(detail.models()).hasSize(2).allMatch(model -> model.sharePercent().equals("50.00"));
    }

    // 同一天多次调整保留全部版本，可从原预警的预算版本回看当时的前后值。
    private void verifyHistory() throws Exception {
        mvc.perform(get(BASE + "/history?throughVersion=0").session(session)).andExpect(status().isBadRequest());
        mvc.perform(get(BASE + "/history?throughVersion=2").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.records.length()").value(2))
                .andExpect(jsonPath("$.records[0].budget.version").value(2))
                .andExpect(jsonPath("$.records[0].budget.dailyCny").value("1"))
                .andExpect(jsonPath("$.records[0].previousDailyCny").value("2"))
                .andExpect(jsonPath("$.records[1].previousEnabled").doesNotExist());
        var all = budgets.history(null, null);
        assertThat(all.records()).hasSize(4);
        assertThat(all.records().getFirst().previousEnabled()).isFalse();
        assertThat(all.records().getFirst().previousWarningPercent()).isEqualTo(70);
        assertThat(all.records().get(1).budget().enabled()).isFalse();
        assertThat(all.records().get(1).previousEnabled()).isTrue();
        assertThat(all.nextVersion()).isNull();
        for (int version = 5; version <= 21; version++) {
            jdbc.update("INSERT INTO cost_budget VALUES (?, '2026-12-26', ?, 80, true, 'ops', NOW(), NULL)",
                    version, version);
        }
        var first = budgets.history(null, null);
        assertThat(first.records()).hasSize(20);
        assertThat(first.records().getLast().budget().version()).isEqualTo(2);
        assertThat(first.records().getLast().previousDailyCny()).isEqualTo("2");
        assertThat(first.nextVersion()).isOne();
        budgets.save("ops", new CostBudgetDTO(21, "22", 80, true), null);
        var last = budgets.history(first.nextVersion(), null);
        assertThat(last.records()).hasSize(1);
        assertThat(last.records().getFirst().budget().version()).isOne();
        assertThat(last.nextVersion()).isNull();
    }

    // 运营应用接口拒绝无效范围，版本前后值、预警记录和角标分别遵循各自范围。
    private void verifyApplicationScope() throws Exception {
        String app = "?appId=budget";
        String initial = CONFIG.replace("version\":1", "version\":0");
        submit(BASE, initial.replace("{", "{\"appId\":\"budget\",")).andExpect(status().isBadRequest());
        submit(BASE + "?appId=missing", initial).andExpect(status().isNotFound());
        submit(BASE + "?appId=", initial).andExpect(status().isNotFound());
        mvc.perform(get(BASE + app).session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.budget").doesNotExist()).andExpect(jsonPath("$.appId").value("budget"))
                .andExpect(jsonPath("$.estimated.amountCny").value("1"));
        long unread = alerts.unread();
        submit(BASE + app, initial).andExpect(status().isOk()).andExpect(jsonPath("$.budget.version").value(23))
                .andExpect(jsonPath("$.estimated.level").value("LIMIT"));
        submit(BASE + app, initial.replace("80", "75")).andExpect(status().isConflict());
        submit(BASE + "/check" + app + "&date=2026-12-25", "").andExpect(status().isOk())
                .andExpect(jsonPath("$.billVersion").doesNotExist()).andExpect(jsonPath("$.budget").doesNotExist());
        mvc.perform(get(BASE + "/history" + app).session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.records.length()").value(1))
                .andExpect(jsonPath("$.records[0].previousDailyCny").doesNotExist());
        mvc.perform(get(BASE + "/alerts" + app + "&unreadOnly=true").session(session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.unread").value(1))
                .andExpect(jsonPath("$.globalUnread").value((int) unread + 1))
                .andExpect(jsonPath("$.records[0].appId").value("budget"))
                .andExpect(jsonPath("$.records[0].appName").value("new-name"));
        assertThat(budgets.report(null, null).budget().version()).isEqualTo(22);
        assertThat(budgets.history(null, null).records().getFirst().budget().version()).isEqualTo(22);
    }

    // 报表限运营查看，支持连续九十天并独立展示已确认账单。
    private void verifyExecution(LocalDate day) throws Exception {
        String path = BASE + "/execution?startDate=";
        String range = path + day.minusDays(88) + "&endDate=" + day.plusDays(1);
        mvc.perform(get(range)).andExpect(status().isUnauthorized());
        mvc.perform(get(range).session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.days.length()").value(90))
                .andExpect(jsonPath("$.confirmed.comparedDays").value(1))
                .andExpect(jsonPath("$.confirmed.amountCny").value("1.6"))
                .andExpect(jsonPath("$.confirmed.budgetCny").value("2"))
                .andExpect(jsonPath("$.estimated.overBudgetDays").value(0))
                .andExpect(jsonPath("$.days[0].missingCount").value(1));
        mvc.perform(get(range + "&appId=missing").session(session)).andExpect(status().isNotFound());
        for (LocalDate start : List.of(day.minusDays(89), day.plusDays(2))) {
            mvc.perform(get(path + start + "&endDate=" + day.plusDays(1)).session(session))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(get(path + day + "&endDate=" + day.plusDays(2)).session(session))
                .andExpect(status().isBadRequest());
    }

    // 核对鉴权、版本、预算、并发处置及应用隔离，关闭异步消息时仍正常产生站内预警。
    @Test
    void budgetLifecycle() throws Exception {
        try {
            assertThat(budgets.report(null, null).budget()).isNull();
            mvc.perform(get(BASE)).andExpect(status().isUnauthorized());
            submit("/admin/v1/session/login", null).andExpect(status().isNoContent());
            mvc.perform(post(BASE).session(session)).andExpect(status().isForbidden());
            firstSetup();
            seed();
            var account = jdbc.queryForMap("SELECT * FROM quota_account");
            submit(BASE, CONFIG).andExpect(status().isOk()).andExpect(jsonPath("$.budget.version").value(2))
                    .andExpect(jsonPath("$.date").value("2026-12-26")).andExpect(jsonPath("$.missingCount").value(1))
                    .andExpect(jsonPath("$.pendingCount").value(1)).andExpect(jsonPath("$.estimated.level").value("WARNING"));
            submit(BASE, CONFIG).andExpect(jsonPath("$.budget.version").value(2));
            submit(BASE, CONFIG.replace("80", "75")).andExpect(status().isConflict());
            var warning = alerts.alerts(true, false, 1, null).records().getFirst();
            assertThat(warning.level()).isEqualTo(Level.WARNING);
            submit(BASE + "/alerts/" + warning.id() + "/ack", "").andExpect(status().isNoContent());
            alerts.acknowledge(warning.id(), "other");
            budgets.scan();
            assertThat(alerts.unread()).isZero();
            assertThat(alerts.alerts(false, false, 1, null).records().getFirst().acknowledgedBy()).isEqualTo("operator");
            jdbc.update("UPDATE model_cost SET amount=1 WHERE request_id='today'");
            assertThat(budgets.report(null, null).estimated().level()).isEqualTo(Level.LIMIT);
            assertThat(alerts.unread()).isZero();
            try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                var first = pool.submit(budgets::scan);
                var second = pool.submit(budgets::scan);
                first.get();
                second.get();
            }
            assertThat(alerts.unread()).isOne();
            LocalDate day = LocalDate.of(2026, 12, 25);
            bills.upload("operator", new ProviderBillDTO("deepseek", "CNY", day, null,
                    List.of(new ProviderBillLineDTO("deepseek-flash", "1.6", "129", "81"))));
            budgets.scan();
            assertThat(budgets.report(day, null).confirmed().amountCny()).isNull();
            assertThat(alerts.unread()).isOne();
            bills.review("operator", day, new ProviderBillReviewDTO(1, "deepseek-flash", "已核实"));
            budgets.scan();
            verifyExecution(day);
            submit(BASE + "/check?date=2026-12-25", "").andExpect(status().isOk())
                    .andExpect(jsonPath("$.confirmed.usedPercent").value("80.00"))
                    .andExpect(jsonPath("$.estimated.usedPercent").value("40.00"));
            assertThat(alerts.alerts(false, false, 1, null).total()).isEqualTo(3);
            assertThat(alerts.alerts(true, false, 1, null).records()).anyMatch(row -> row.basis() == Basis.CONFIRMED
                    && row.budgetVersion() == 1 && row.billVersion() == 1 && row.level() == Level.WARNING);
            mvc.perform(get(BASE + "/alerts/unread-count").session(session)).andExpect(content().string("2"));
            mvc.perform(get(BASE + "/alerts?unreadOnly=true").session(session))
                    .andExpect(jsonPath("$.records.length()").value(2));
            budgets.save("operator", new CostBudgetDTO(2, "0.1", 70, false), null);
            budgets.scan();
            assertThat(budgets.check(null, null).estimated().level()).isNull();
            assertThat(budgets.report(day, null).budget().enabled()).isTrue();
            assertThat(budgets.check(day, null).monitoringEnabled()).isFalse();
            assertThat(alerts.unread()).isEqualTo(2);
            verifyResolution(warning.id(), day);
            verifyRankedSources();
            verifyHistory();
            verifyApplicationScope();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM message_outbox", Integer.class)).isZero();
            jdbc.update("""
                    INSERT INTO message_outbox(id,event_type,status,due_at) VALUES (?,'COST_ALERT','FAILED',NULL)
                    """, warning.id());
            mvc.perform(get("/admin/v1/messages").session(session)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.enabled").value(false)).andExpect(jsonPath("$.failed").value(1));
            mvc.perform(get("/admin/v1/messages/monitor").session(session)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.enabled").value(false)).andExpect(jsonPath("$.transport").doesNotExist())
                    .andExpect(jsonPath("$.failures[0].code").value("UNKNOWN"));
            submit("/admin/v1/messages/" + warning.id() + "/retry", "{\"retryCount\":0}")
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MESSAGES_DISABLED"));
            assertThat(jdbc.queryForMap("SELECT * FROM quota_account")).isEqualTo(account);
        } finally {
            assertThat(jdbc.queryForObject("SELECT DATABASE()", String.class)).isEqualTo(DB);
            jdbc.execute("DROP DATABASE " + DB);
        }
    }
}
