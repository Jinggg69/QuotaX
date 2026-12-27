package com.quotax.server.budget;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quotax.common.CostBudgetConstants.Basis;
import com.quotax.common.CostBudgetConstants.Level;
import com.quotax.common.QuotaConstants;
import com.quotax.pojo.dto.CostBudgetDTO;
import com.quotax.pojo.dto.ProviderBillDTO;
import com.quotax.pojo.dto.ProviderBillLineDTO;
import com.quotax.pojo.dto.ProviderBillReviewDTO;
import com.quotax.server.providerbilling.ProviderBillService;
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
        "quotax.billing.enabled=false", "quotax.reconciliation.enabled=false"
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

    // 同时构造今日、昨日、缺价、模拟和待核验记录，只有真实已结算费用进入估算。
    private void seed() {
        jdbc.update("INSERT INTO cost_budget VALUES (1, '2026-12-25', 2, 80, true, 'ops', NOW())");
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

    // 核对鉴权、版本冲突、阈值升级、并发去重、历史确认费用、已读和暂停。
    @Test
    void budgetLifecycle() throws Exception {
        try {
            assertThat(budgets.report(null).budget()).isNull();
            mvc.perform(get(BASE)).andExpect(status().isUnauthorized());
            submit("/admin/v1/session/login", null).andExpect(status().isNoContent());
            mvc.perform(post(BASE).session(session)).andExpect(status().isForbidden());
            submit(BASE, CONFIG.replace("80", "100")).andExpect(status().isBadRequest());
            submit(BASE, CONFIG.replace("\"1\"", "\"0\"")).andExpect(status().isBadRequest());
            seed();
            var account = jdbc.queryForMap("SELECT * FROM quota_account");
            submit(BASE, CONFIG).andExpect(status().isOk()).andExpect(jsonPath("$.budget.version").value(2))
                    .andExpect(jsonPath("$.date").value("2026-12-26")).andExpect(jsonPath("$.missingCount").value(1))
                    .andExpect(jsonPath("$.pendingCount").value(1)).andExpect(jsonPath("$.estimated.level").value("WARNING"));
            submit(BASE, CONFIG).andExpect(jsonPath("$.budget.version").value(2));
            submit(BASE, CONFIG.replace("80", "75")).andExpect(status().isConflict());
            var warning = budgets.alerts(true, 1).records().getFirst();
            assertThat(warning.level()).isEqualTo(Level.WARNING);
            submit(BASE + "/alerts/" + warning.id() + "/ack", "").andExpect(status().isNoContent());
            budgets.acknowledge(warning.id(), "other");
            budgets.scan();
            assertThat(budgets.unread()).isZero();
            assertThat(budgets.alerts(false, 1).records().getFirst().acknowledgedBy()).isEqualTo("operator");
            jdbc.update("UPDATE model_cost SET amount=1 WHERE request_id='today'");
            assertThat(budgets.report(null).estimated().level()).isEqualTo(Level.LIMIT);
            assertThat(budgets.unread()).isZero();
            try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                var first = pool.submit(budgets::scan);
                var second = pool.submit(budgets::scan);
                first.get();
                second.get();
            }
            assertThat(budgets.unread()).isOne();
            LocalDate day = LocalDate.of(2026, 12, 25);
            bills.upload("operator", new ProviderBillDTO("deepseek", "CNY", day, null,
                    List.of(new ProviderBillLineDTO("deepseek-flash", "1.6", "129", "81"))));
            budgets.scan();
            assertThat(budgets.report(day).confirmed().amountCny()).isNull();
            assertThat(budgets.unread()).isOne();
            bills.review("operator", day, new ProviderBillReviewDTO(1, "deepseek-flash", "已核实"));
            budgets.scan();
            submit(BASE + "/check?date=2026-12-25", "").andExpect(status().isOk())
                    .andExpect(jsonPath("$.confirmed.usedPercent").value("80.00"))
                    .andExpect(jsonPath("$.estimated.usedPercent").value("40.00"));
            assertThat(budgets.alerts(false, 1).total()).isEqualTo(3);
            assertThat(budgets.alerts(true, 1).records()).anyMatch(row -> row.basis() == Basis.CONFIRMED
                    && row.budgetVersion() == 1 && row.billVersion() == 1 && row.level() == Level.WARNING);
            mvc.perform(get(BASE + "/alerts/unread-count").session(session)).andExpect(content().string("2"));
            mvc.perform(get(BASE + "/alerts?unreadOnly=true").session(session))
                    .andExpect(jsonPath("$.records.length()").value(2));
            budgets.save("operator", new CostBudgetDTO(2, "0.1", 70, false));
            budgets.scan();
            assertThat(budgets.check(null).estimated().level()).isNull();
            assertThat(budgets.report(day).budget().enabled()).isTrue();
            assertThat(budgets.check(day).monitoringEnabled()).isFalse();
            assertThat(budgets.unread()).isEqualTo(2);
            assertThat(jdbc.queryForMap("SELECT * FROM quota_account")).isEqualTo(account);
        } finally {
            assertThat(jdbc.queryForObject("SELECT DATABASE()", String.class)).isEqualTo(DB);
            jdbc.execute("DROP DATABASE " + DB);
        }
    }
}
