package com.quotax.server.provider;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quotax.common.DeepSeekConstants;
import com.quotax.pojo.dto.DemoCallDTO;
import com.quotax.pojo.dto.ParametersDTO;
import com.quotax.pojo.dto.ReceiptDTO;
import com.quotax.server.pricing.DefaultPricingPolicy;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DeepSeekProviderGatewayTest {
    static final String RESPONSE = """
            {"id":"ds-123","model":"deepseek-flash","choices":[{"finish_reason":"stop",
              "message":{"content":"BILLING"}}],"usage":{"prompt_tokens":40,"completion_tokens":5,"total_tokens":45}}
            """;
    private final AtomicInteger hits = new AtomicInteger();
    private final AtomicReference<String> request = new AtomicReference<>();
    private final AtomicReference<String> auth = new AtomicReference<>();
    private final ParametersDTO params = new ParametersDTO("申请发票", null);
    private HttpServer server;
    private DeepSeekProviderGateway gateway;

    // 只监听本机随机端口，所有用例均使用假密钥。
    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        gateway = localGateway(Duration.ofSeconds(3));
    }

    // 构造只指向本机服务的适配器。
    private DeepSeekProviderGateway localGateway(Duration timeout) {
        return new DeepSeekProviderGateway(HttpClient.newHttpClient(),
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/chat/completions"),
                "local-test", DeepSeekConstants.DEFAULT_MODEL, timeout);
    }

    // 停止测试服务器并回收连接。
    @AfterEach
    void stop() {
        server.stop(0);
        gateway.close();
    }

    // 记录请求并模拟供应商响应。
    private void reply(int code, String body) {
        server.createContext("/chat/completions", exchange -> {
            try (exchange) {
                hits.incrementAndGet();
                auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
                request.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(code, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
    }

    // 验证真实 HTTP 报文、正确回执和本地编号隔离，拒绝演示和重复生成。
    @Test
    void dispatchesOnce() throws IOException {
        reply(200, RESPONSE);
        var result = gateway.invokeWithResult("local", "classify", params, null);
        assertThat(auth.get()).isEqualTo("Bearer local-test");
        var json = new ObjectMapper().readTree(request.get());
        assertThat(json.at("/messages/1/content").asText()).isEqualTo(params.text());
        assertThat(json.at("/max_tokens").asInt()).isEqualTo(32);
        assertThat(result.receipt()).isEqualTo(new ReceiptDTO("local", ReceiptDTO.Outcome.SUCCESS, 40L, 5L));
        assertThat(result.trace().responseId()).isEqualTo("ds-123");
        assertThat(result.trace().finishReason()).isEqualTo("stop");
        assertThat(result.result()).isEqualTo("分类结果: BILLING");
        assertThat(gateway.findResult("local")).isEmpty();
        assertThatThrownBy(() -> gateway.invokeWithResult("demo", "classify", params, DemoCallDTO.Scenario.SUCCESS))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(hits.get()).isEqualTo(1);
    }

    // 明确拒绝释放冻结并提示供应商账户问题，其他异常不重试且不泄露正文。
    @ParameterizedTest
    @ValueSource(ints = {400, 401, 402, 422, 429, 500, 503, 200, 302})
    void handlesErrors(int status) {
        reply(status, "secret-error-detail");
        var result = gateway.invokeWithResult("local", "classify", params, null);
        assertThat(result.receipt().outcome()).isEqualTo(status >= 400 && status < 500
                ? ReceiptDTO.Outcome.FREE_FAILURE : ReceiptDTO.Outcome.PROCESSING);
        assertThat(result.reason()).doesNotContain("secret-error-detail", "local-test");
        if (status == 402) {
            assertThat(result.reason()).contains("DeepSeek", "供应商账户余额");
        }
        assertThat(hits.get()).isEqualTo(1);
    }

    // 截断响应保留供应商编号和原始用量但不自动结算。
    @Test
    void keepsEvidenceOnTruncation() {
        reply(200, RESPONSE.replace("stop", "length"));
        var result = gateway.invokeWithResult("local", "summary", new ParametersDTO("会议", 5), null);
        assertThat(result.receipt().outcome()).isEqualTo(ReceiptDTO.Outcome.PROCESSING);
        assertThat(result.trace().finishReason()).isEqualTo("length");
        assertThat(result.trace().responseId()).isEqualTo("ds-123");
        assertThat(result.receipt().inputTokens()).isEqualTo(40);
        assertThat(result.result()).isNull();
    }

    // 响应头已到达但内容迟迟未结束时仍执行总超时。
    @Test
    void limitsSlowBody() {
        server.createContext("/chat/completions", exchange -> {
            hits.incrementAndGet();
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().flush();
        });
        try (var shortCall = localGateway(Duration.ofMillis(500))) {
            var result = shortCall.invokeWithResult("local", "classify", params, null);
            assertThat(result.receipt().outcome()).isEqualTo(ReceiptDTO.Outcome.PROCESSING);
            assertThat(result.reason()).contains("超时");
            assertThat(hits.get()).isEqualTo(1);
        }
    }

    // 缺省保持模拟模式，真实模式验证配置及两种路由的完整消息用量估算。
    @Test
    void validatesConfiguration() {
        var runner = new ApplicationContextRunner()
                .withInitializer(ctx -> ctx.getBeanFactory().setConversionService(new ApplicationConversionService()))
                .withUserConfiguration(DeepSeekConfig.class, MockProviderGateway.class);
        runner.withPropertyValues("quotax.provider.type=mock")
                .run(ctx -> assertThat(ctx.getBean(ProviderGateway.class)).isInstanceOf(MockProviderGateway.class));
        var real = runner.withPropertyValues("quotax.provider.type=deepseek");
        real.withPropertyValues("quotax.provider.deepseek.api-key=").run(ctx -> assertThat(ctx).hasFailed());
        var enabled = real.withPropertyValues("quotax.provider.deepseek.api-key=test-only");
        enabled.withPropertyValues("quotax.provider.deepseek.model=bad").run(ctx -> assertThat(ctx).hasFailed());
        enabled.withPropertyValues("quotax.provider.deepseek.request-timeout=60s").run(ctx -> assertThat(ctx).hasFailed());
        enabled.run(ctx -> {
            assertThat(ctx).hasSingleBean(ProviderGateway.class);
            var provider = ctx.getBean(ProviderGateway.class);
            assertThat(provider.supportsDemoScenarios()).isFalse();
            var summary = new DefaultPricingPolicy().validateAndNormalize("summary", new ParametersDTO("摘要", 10));
            assertThat(provider.estimateUsage(summary).inputTokens()).isGreaterThan(summary.inputUpperBound());
            var classify = new DefaultPricingPolicy().validateAndNormalize("classify", params);
            assertThat(provider.estimateUsage(classify).inputTokens()).isGreaterThan(0);
            assertThat(provider.estimateUsage(classify).maxOutputTokens()).isEqualTo(DeepSeekConstants.CLASSIFY_OUTPUT_LIMIT);
        });
    }
}
