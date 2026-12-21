package com.quotax.server.provider;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quotax.common.DeepSeekConstants;
import com.quotax.common.QuotaConstants;
import com.quotax.pojo.dto.ActionDTO;
import com.quotax.pojo.dto.CallingApplicationDTO;
import com.quotax.pojo.dto.GrantDTO;
import com.quotax.pojo.dto.ParametersDTO;
import com.quotax.pojo.vo.CallVO;
import com.quotax.server.billing.BillingService;
import com.quotax.server.cost.CostAnalysisService;
import com.quotax.server.cost.ModelCostService;
import com.quotax.server.gateway.CallService;
import com.quotax.server.quota.QuotaService;
import com.quotax.server.reconciliation.ReconciliationService;
import com.quotax.server.web.ApiException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named = "QUOTAX_TEST_DB_PASSWORD", matches = ".+")
@AutoConfigureMockMvc
@SpringBootTest(properties = {
        "spring.datasource.username=quotax_test", "spring.datasource.password=${QUOTAX_TEST_DB_PASSWORD}",
        "quotax.operator.username=Havertz", "quotax.operator.password=test-only", "quotax.provider.type=deepseek",
        "quotax.provider.deepseek.api-key=test-only", "quotax.rate-limit.enabled=false",
        "quotax.recovery.enabled=false", "quotax.billing.enabled=false", "quotax.reconciliation.enabled=false"
})
class DeepSeekAcceptanceTest {
    private static final String DATABASE = "quotax_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final AtomicInteger HITS = new AtomicInteger();
    private static HttpServer server;
    @TestBean(enforceOverride = true)
    DeepSeekProviderGateway deepSeekProviderGateway;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired CallService calls;
    @Autowired QuotaService quota;
    @Autowired BillingService billing;
    @Autowired ModelCostService costs;
    @Autowired CostAnalysisService analysis;
    @Autowired ReconciliationService reconciliation;

    // 限定测试库为本机隔离的随机库。
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        int port = Integer.parseInt(System.getenv().getOrDefault("QUOTAX_TEST_DB_PORT", "3306"));
        registry.add("spring.datasource.url", () -> "jdbc:mysql://127.0.0.1:" + port + "/" + DATABASE
                + "?createDatabaseIfNotExist=true&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true");
    }

    // 替换生产适配器的网络目标，只在本机应答带缓存用量的摘要、分类、明确拒绝及故障。
    static DeepSeekProviderGateway deepSeekProviderGateway() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            try (exchange) {
                HITS.incrementAndGet();
                String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                int status = request.contains("reject-me") ? 401 : request.contains("fail-me") ? 503 : 200;
                String response = DeepSeekProviderGatewayTest.RESPONSE
                        .replace("\"id\"", "\"created\":1797868860,\"id\"")
                        .replace("\"total_tokens\":45", "\"total_tokens\":45,\"prompt_cache_hit_tokens\":8,\"prompt_cache_miss_tokens\":32");
                byte[] body = response.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        return new DeepSeekProviderGateway(HttpClient.newHttpClient(),
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/chat/completions"),
                "test-only", DeepSeekConstants.DEFAULT_MODEL, Duration.ofSeconds(5));
    }

    // 停止本机测试端点。
    @AfterAll
    static void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    // 在上海午夜两侧插入独立核算样本，验证分析与每日汇总一致且不包含 Mock。
    private void verifyAggregationAcrossPages() {
        String app = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO application (id, name) VALUES (?, ?)", app, "汇总样例");
        jdbc.update("""
                INSERT INTO gateway_call (request_id, app_id, idempotency_key, route_code, request_fingerprint,
                    pricing_version, pricing_mode, reserved_points, charged_points, input_tokens, output_tokens,
                    provider_request_id, status, reserve_ledger_id, created_at, updated_at, provider_type, model_name)
                WITH RECURSIVE sample(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM sample WHERE n < 1000)
                SELECT UUID(), ?, n, 'summary', 'digest', 'v1', 'TOKEN', 500, 291, 129, 81, UUID(), 'SETTLED',
                    UUID(), '2026-12-22 15:59:59', '2026-12-22 16:00:01', 'deepseek', 'deepseek-flash' FROM sample
                """, app);
        jdbc.update("""
                INSERT INTO model_cost (request_id, cache_hit, cache_miss, amount)
                SELECT request_id, 0, 129, 0.000453 FROM gateway_call WHERE app_id = ?
                """, app);
        LocalDate day = LocalDate.of(2026, 12, 22);
        var report = costs.report(day, app, null, 2);
        assertThat(report.records()).hasSize(report.pageSize());
        assertThat(report.summary().estimated()).isEqualTo(1000);
        assertThat(new BigDecimal(report.summary().estimatedCny())).isEqualByComparingTo("0.453");
        assertThat(costs.report(day.plusDays(1), app, null, 1).summary().total()).isZero();
        var range = analysis.analyze(day, day.plusDays(1), app, "deepseek-flash");
        assertThat(range.summary().estimatedCny()).isEqualTo(report.summary().estimatedCny());
        assertThat(range.trend().getFirst().metrics().total()).isEqualTo(1000);
        assertThat(range.trend().getLast().metrics().total()).isZero();
        assertThat(range.summary().cacheHitPercent()).isEqualTo("0.00");
        assertThat(range.summary().chargedPoints()).isEqualTo("291000");
        jdbc.update("UPDATE gateway_call SET provider_type='mock' WHERE app_id=? AND idempotency_key='1'", app);
        assertThat(costs.report(day, app, null, 1).summary().total()).isEqualTo(999);
        assertThat(analysis.analyze(day, day, app, null).summary().total()).isEqualTo(999);
    }

    // 验证跨日归属、加权命中率、缺失与异常状态以及应用榜外金额。
    private void verifyAnalysis() {
        LocalDate day = LocalDate.of(2025, 8, 1);
        for (int i = 0; i < 12; i++) {
            String app = "analysis-" + i;
            jdbc.update("INSERT INTO application (id,name) VALUES (?,?)", app, app);
            jdbc.update("""
                    INSERT INTO gateway_call (request_id, app_id, idempotency_key, route_code, request_fingerprint,
                        pricing_version, pricing_mode, reserved_points, charged_points, input_tokens, output_tokens,
                        provider_request_id, status, reserve_ledger_id, created_at, updated_at, provider_type, model_name)
                    VALUES (?,?, UUID(),'summary','digest','v1','TOKEN',500,20,10,5,UUID(),'SETTLED',UUID(),
                        '2025-08-01 15:59:59','2025-08-02 00:00:01','deepseek','deepseek-flash')
                    """, app, app);
            jdbc.update("INSERT INTO model_cost (request_id,cache_hit,cache_miss,amount) VALUES (?,10,0,1)", app);
        }
        var ranking = analysis.analyze(day, day, null, null);
        assertThat(ranking.applications()).hasSize(10);
        assertThat(ranking.applications().getFirst().sharePercent()).isEqualTo("8.33");
        jdbc.update("""
                UPDATE gateway_call SET created_at='2025-08-01 16:00:00', app_id='analysis-0',
                model_name='deepseek-v4-pro', input_tokens=90 WHERE request_id='analysis-1'
                """);
        jdbc.update("UPDATE model_cost SET cache_hit=0, cache_miss=90, amount=3 WHERE request_id='analysis-1'");
        jdbc.update("UPDATE gateway_call SET app_id='analysis-0' WHERE request_id IN ('analysis-2','analysis-3','analysis-4')");
        jdbc.update("UPDATE model_cost SET amount=NULL, cache_miss=100 WHERE request_id='analysis-2'");
        jdbc.update("UPDATE gateway_call SET status='PENDING_REVIEW' WHERE request_id='analysis-3'");
        jdbc.update("UPDATE gateway_call SET status='RELEASED' WHERE request_id='analysis-4'");
        var range = analysis.analyze(day, day.plusDays(1), "analysis-0", null);
        var totals = range.summary();
        assertThat(totals.total()).isEqualTo(5);
        assertThat(totals.estimated()).isEqualTo(2);
        assertThat(totals.missing()).isOne();
        assertThat(totals.pending()).isOne();
        assertThat(totals.chargedPoints()).isEqualTo("60");
        assertThat(totals.inputTokens()).isEqualTo("110");
        assertThat(totals.outputTokens()).isEqualTo("15");
        assertThat(totals.cacheHitPercent()).isEqualTo("10.00");
        assertThat(totals.cacheInputTokens()).isEqualTo("100");
        assertThat(new BigDecimal(totals.estimatedCny())).isEqualByComparingTo("4");
        assertThat(range.models()).hasSize(2);
        assertThat(range.models().getFirst().sharePercent()).isEqualTo("75.00");
        assertThat(range.trend().getFirst().metrics().total()).isEqualTo(4);
        assertThat(range.trend().getLast().metrics().total()).isOne();
        var pro = analysis.analyze(day, day.plusDays(1), "analysis-0", "deepseek-v4-pro");
        assertThat(pro.summary().total()).isOne();
        assertThat(pro.trend().getFirst().metrics().estimatedCny()).isNull();
        jdbc.update("UPDATE model_cost SET cache_miss=0 WHERE request_id='analysis-2'");
        assertThat(analysis.analyze(day, day, "analysis-0", null).summary().cacheInputTokens()).isEqualTo("20");
    }

    // 通过真实会话和 CSRF 校验运营试算及分析权限，并检查额度不足不会冻结或派发。
    private void verifyEstimates(String secret) throws Exception {
        String url = "/admin/v1/calls/summary/estimate";
        String text = "a".repeat(707 - DeepSeekConstants.MESSAGE_OVERHEAD_TOKENS
                - DeepSeekConstants.SUMMARY_PROMPT.getBytes(StandardCharsets.UTF_8).length);
        var json = new ObjectMapper();
        String body = json.writeValueAsString(new ParametersDTO(text, 200));
        var before = quota.balance();
        var session = new MockHttpSession();
        String reportPath = "/admin/v1/model-costs/analysis?startDate=2026-12-01&endDate=2026-12-07";
        mvc.perform(get(reportPath)).andExpect(status().isUnauthorized());
        var csrf = json.readTree(mvc.perform(get("/admin/v1/session/csrf").session(session))
                .andReturn().getResponse().getContentAsByteArray());
        String headerName = csrf.get("headerName").asText();
        mvc.perform(post(url).session(session).header(headerName, csrf.get("token").asText())
                        .contentType("application/json").content(body)).andExpect(status().isUnauthorized());
        mvc.perform(post("/admin/v1/session/login").session(session).header(headerName, csrf.get("token").asText())
                        .param("username", "Havertz").param("password", "test-only")).andExpect(status().isNoContent());
        mvc.perform(get(reportPath).session(session)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.summary.total").value(0)).andExpect(jsonPath("$.trend.length()").value(7));
        mvc.perform(get("/admin/v1/model-costs/analysis?startDate=2026-12-07&endDate=2026-12-01").session(session))
                .andExpect(status().isBadRequest());
        mvc.perform(post(url).session(session).contentType("application/json").content(body)).andExpect(status().isForbidden());
        String token = json.readTree(mvc.perform(get("/admin/v1/session/csrf").session(session))
                .andReturn().getResponse().getContentAsByteArray()).get("token").asText();
        mvc.perform(post(url).session(session).header(headerName, token).contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.estimatedInputTokens").value(707))
                .andExpect(jsonPath("$.availablePoints").value("1000"))
                .andExpect(jsonPath("$.reservedPoints").value("1107"))
                .andExpect(jsonPath("$.shortfallPoints").value("107"))
                .andExpect(jsonPath("$.affordableMaxOutputTokens").value(146))
                .andExpect(jsonPath("$.text").doesNotExist());
        mvc.perform(post(url).session(session).header(headerName, token).contentType("application/json")
                        .content(json.writeValueAsString(new ParametersDTO(text, 100))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.reservedPoints").value("907"));
        mvc.perform(post("/admin/v1/calls/classify/estimate").session(session).header(headerName, token)
                        .contentType("application/json").content(json.writeValueAsString(new ParametersDTO(text, null))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.reservedPoints").value("5"))
                .andExpect(jsonPath("$.maxOutputTokens").value(32));
        mvc.perform(post("/v1/calls/summary").header("Authorization", "Bearer " + secret)
                        .header("Idempotency-Key", "insufficient").contentType("application/json").content(body))
                .andExpect(status().isPaymentRequired()).andExpect(jsonPath("$.code").value("INSUFFICIENT_QUOTA"));
        assertThat(HITS.get()).isZero();
        assertThat(quota.balance()).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quota_ledger", Integer.class)).isOne();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM gateway_call", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM model_cost", Integer.class)).isZero();
    }

    // 验证运营试算、应用鉴权、派发、事务计费、幂等、核验、审批、流水与成本分析，最后清理专用库。
    @Test
    void settlesOrReviewsWithoutDuplicateDispatch() throws Exception {
        try {
            var app = new CallingApplicationDTO(UUID.randomUUID().toString());
            jdbc.update("INSERT INTO application (id, name) VALUES (?, ?)", app.id(), "联调应用");
            quota.grant("operator", new GrantDTO("grant", "1000", "联调额度"));
            String secret = "qx_" + "a".repeat(43);
            jdbc.update("INSERT INTO api_key(id, application_id, digest, key_prefix) VALUES (?,?,SHA2(?,256),?)",
                    UUID.randomUUID().toString(), app.id(), secret, secret.substring(0, 12));
            verifyEstimates(secret);
            quota.grant("operator", new GrantDTO("additional", "4000", "追加联调额度"));
            mvc.perform(post("/v1/calls/summary")).andExpect(status().isUnauthorized());
            mvc.perform(post("/v1/calls/summary").header("Authorization", "Bearer " + secret)
                            .header("Idempotency-Key", "first").contentType("application/json")
                            .content("{\"text\":\"会议纪要\",\"maxOutputTokens\":100}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.chargedPoints").value("50"))
                    .andExpect(jsonPath("$.inputTokens").value(40)).andExpect(jsonPath("$.outputTokens").value(5));
            var summary = new ParametersDTO("会议纪要", 100);
            var settled = calls.submit(app, "summary", "first", summary);
            assertThat(settled.reservedPoints()).isEqualTo(calls.estimate("summary", summary).reservedPoints());
            assertThat(settled.status()).isEqualTo(CallVO.Status.SETTLED);
            assertThat(settled.chargedPoints()).isEqualTo("50");
            assertThat(Long.parseLong(settled.reservedPoints())).isGreaterThan(204);
            assertThat(calls.submit(app, "summary", "first", summary)).isEqualTo(settled);
            assertThat(HITS.get()).isEqualTo(1);
            var usage = billing.usage(app.id(), null, null).getFirst();
            assertThat(usage.providerType()).isEqualTo("deepseek");
            assertThat(usage.upstreamResponseId()).isEqualTo("ds-123");
            assertThat(usage.upstreamModel()).isEqualTo("deepseek-flash");
            assertThat(usage.latencyMs()).isNotNegative();
            assertThat(usage.call().result()).isNull();
            assertThat(usage.cost().cacheHit()).isEqualTo(8);
            assertThat(usage.cost().cacheMiss()).isEqualTo(32);
            assertThat(usage.cost().priceVersion()).isEqualTo(LocalDate.of(2026, 12, 21));
            assertThat(new BigDecimal(usage.cost().estimatedCny())).isEqualByComparingTo("0.00005216");
            assertThat(costs.prices()).hasSize(2);
            assertThat(calls.submit(app, "classify", "second", new ParametersDTO("发票", null)).chargedPoints()).isEqualTo("5");
            assertThat(calls.submit(app, "summary", "reject", new ParametersDTO("reject-me", 90)).status())
                    .isEqualTo(CallVO.Status.RELEASED);
            var pending = new ParametersDTO("fail-me", 100);
            var manual = calls.submit(app, "summary", "manual", pending);
            assertThat(manual.status()).isEqualTo(CallVO.Status.PENDING_REVIEW);
            var call = calls.findCallByRequestId(manual.requestId());
            assertThat(call.nextCheckAt()).isNull();
            calls.recover(call);
            assertThat(calls.submit(app, "summary", "manual", pending)).isEqualTo(manual);
            assertThat(HITS.get()).isEqualTo(4);
            LocalDate pendingDay = call.createdAt().atZone(QuotaConstants.BOOKING_ZONE).toLocalDate();
            assertThat(costs.report(pendingDay, app.id(), null, 1).summary().pending()).isEqualTo(1);
            var diff = reconciliation.scan(null).getFirst();
            assertThat(diff.actual()).isEqualTo("DEEPSEEK_PENDING_REVIEW");
            var confirm = new ActionDTO(ActionDTO.ActionType.CONFIRM_USAGE, "confirm", "核实", 10L, 5L);
            assertThat(reconciliation.act("operator", diff.id(), confirm).status()).isEqualTo("RESOLVED");
            reconciliation.act("operator", diff.id(), confirm);
            assertThatThrownBy(() -> reconciliation.act("operator", diff.id(),
                    new ActionDTO(ActionDTO.ActionType.CONFIRM_USAGE, "confirm", "核实", 20L, 5L)))
                    .isInstanceOf(ApiException.class);
            assertThat(calls.find(app, manual.requestId()).chargedPoints()).isEqualTo("20");
            var unpaid = calls.submit(app, "summary", "free", pending);
            var free = reconciliation.scan(null).stream().filter(d -> d.status().equals("OPEN")).findFirst().orElseThrow();
            reconciliation.act("operator", free.id(), new ActionDTO(ActionDTO.ActionType.CONFIRM_FREE, "free", "未计费凭证"));
            assertThat(calls.find(app, unpaid.requestId()).status()).isEqualTo(CallVO.Status.RELEASED);
            assertThat(quota.balance().available()).isEqualTo("4925");
            assertThat(quota.balance().held()).isEqualTo("0");
            var over = calls.submit(app, "summary", "over", pending);
            var check = reconciliation.scan(null).stream().filter(d -> d.status().equals("OPEN")).findFirst().orElseThrow();
            reconciliation.act("operator", check.id(), new ActionDTO(ActionDTO.ActionType.CONFIRM_USAGE,
                    "actual", "超出预占", 1000L, 100L));
            var cap = reconciliation.differences("OPEN").getFirst();
            assertThat(cap.rule()).isEqualTo("OVER_CAP_CHARGE");
            reconciliation.act("operator", cap.id(), new ActionDTO(ActionDTO.ActionType.APPROVE_CAP, "cap", "按上限"));
            assertThat(calls.find(app, over.requestId()).chargedPoints()).isEqualTo(over.reservedPoints());
            assertThat(quota.balance().held()).isEqualTo("0");
            assertThat(HITS.get()).isEqualTo(6);
            LocalDate day = usage.calledAt().atZone(QuotaConstants.BOOKING_ZONE).toLocalDate();
            var daily = costs.report(day, app.id(), DeepSeekConstants.DEFAULT_MODEL, 1);
            assertThat(daily.records()).hasSize(6);
            assertThat(daily.summary().estimated()).isEqualTo(2);
            assertThat(daily.summary().missing()).isEqualTo(2);
            assertThat(new BigDecimal(daily.summary().estimatedCny())).isEqualByComparingTo("0.00010432");
            assertThat(costs.report(day, app.id(), "deepseek-v4-pro", 1).summary().estimatedCny()).isNull();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM model_cost", Integer.class)).isEqualTo(6);
            verifyAggregationAcrossPages();
            verifyAnalysis();
        } finally {
            assertThat(jdbc.queryForObject("SELECT DATABASE()", String.class)).isEqualTo(DATABASE);
            jdbc.execute("DROP DATABASE " + DATABASE);
        }
    }
}
