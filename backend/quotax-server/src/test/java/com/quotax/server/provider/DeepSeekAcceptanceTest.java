package com.quotax.server.provider;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.quotax.common.DeepSeekConstants;
import com.quotax.pojo.dto.ActionDTO;
import com.quotax.pojo.dto.CallingApplicationDTO;
import com.quotax.pojo.dto.GrantDTO;
import com.quotax.pojo.dto.ParametersDTO;
import com.quotax.pojo.vo.CallVO;
import com.quotax.server.billing.BillingService;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named = "QUOTAX_TEST_DB_PASSWORD", matches = ".+")
@AutoConfigureMockMvc
@SpringBootTest(properties = {
        "spring.datasource.username=quotax_test", "spring.datasource.password=${QUOTAX_TEST_DB_PASSWORD}",
        "quotax.operator.password=test-only", "quotax.provider.type=deepseek",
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
    @Autowired ReconciliationService reconciliation;

    // 限定测试库为本机隔离的随机库。
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        int port = Integer.parseInt(System.getenv().getOrDefault("QUOTAX_TEST_DB_PORT", "3306"));
        registry.add("spring.datasource.url", () -> "jdbc:mysql://127.0.0.1:" + port + "/" + DATABASE
                + "?createDatabaseIfNotExist=true&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true");
    }

    // 替换生产适配器的网络目标，只在本机应答摘要、分类、明确拒绝及故障。
    static DeepSeekProviderGateway deepSeekProviderGateway() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            try (exchange) {
                HITS.incrementAndGet();
                String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                int status = request.contains("reject-me") ? 401 : request.contains("fail-me") ? 503 : 200;
                byte[] body = DeepSeekProviderGatewayTest.RESPONSE.getBytes(StandardCharsets.UTF_8);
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

    // 验证应用鉴权、HTTP 派发、事务计费、幂等、追踪、核验、审批及流水，最后清理专用库。
    @Test
    void settlesOrReviewsWithoutDuplicateDispatch() throws Exception {
        try {
            var app = new CallingApplicationDTO(UUID.randomUUID().toString());
            jdbc.update("INSERT INTO application (id, name) VALUES (?, ?)", app.id(), "联调应用");
            quota.grant("operator", new GrantDTO("grant", "5000", "联调额度"));
            String secret = "qx_" + "a".repeat(43);
            jdbc.update("INSERT INTO api_key(id, application_id, digest, key_prefix) VALUES (?,?,SHA2(?,256),?)",
                    UUID.randomUUID().toString(), app.id(), secret, secret.substring(0, 12));
            mvc.perform(post("/v1/calls/summary")).andExpect(status().isUnauthorized());
            mvc.perform(post("/v1/calls/summary").header("Authorization", "Bearer " + secret)
                            .header("Idempotency-Key", "first").contentType("application/json")
                            .content("{\"text\":\"会议纪要\",\"maxOutputTokens\":100}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.chargedPoints").value("50"))
                    .andExpect(jsonPath("$.inputTokens").value(40)).andExpect(jsonPath("$.outputTokens").value(5));
            var summary = new ParametersDTO("会议纪要", 100);
            var settled = calls.submit(app, "summary", "first", summary);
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
        } finally {
            assertThat(jdbc.queryForObject("SELECT DATABASE()", String.class)).isEqualTo(DATABASE);
            jdbc.execute("DROP DATABASE " + DATABASE);
        }
    }
}
