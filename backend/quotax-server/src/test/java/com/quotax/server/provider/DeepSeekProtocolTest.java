package com.quotax.server.provider;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quotax.common.DeepSeekConstants;
import com.quotax.pojo.dto.ParametersDTO;
import com.quotax.pojo.dto.ReceiptDTO;
import com.quotax.server.pricing.DefaultPricingPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static com.quotax.common.GatewayConstants.ROUTE_CLASSIFY;
import static com.quotax.common.GatewayConstants.ROUTE_SUMMARY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DeepSeekProtocolTest {
    private static final String RESPONSE = """
            {
              "id":"remote-id", "model":"deepseek-flash", "created":1,
              "choices":[{"index":0, "finish_reason":"stop",
                "message":{"role":"assistant","content":"BILLING","reasoning_content":"不应返回"}}],
              "usage":{"prompt_tokens":80,"completion_tokens":30,"total_tokens":110,"prompt_cache_hit_tokens":20}
            }
            """;
    private final DefaultPricingPolicy pricing = new DefaultPricingPolicy();

    // 验证系统提示与用户文本独立、输出受限，且真实请求估算不影响模拟预占。
    @Test
    void buildsSummaryRequest() throws IOException {
        var call = pricing.validateAndNormalize(ROUTE_SUMMARY, new ParametersDTO("  示例📝  ", 200));
        var request = DeepSeekProtocol.request(DeepSeekConstants.DEFAULT_MODEL, call);
        ObjectMapper mapper = new ObjectMapper();
        var json = mapper.readTree(mapper.writeValueAsBytes(request));
        assertThat(json.at("/model").asText()).isEqualTo("deepseek-flash");
        assertThat(json.at("/messages/0/role").asText()).isEqualTo("system");
        assertThat(json.at("/messages/1/role").asText()).isEqualTo("user");
        assertThat(json.at("/messages/1/content").asText()).isEqualTo("示例📝");
        assertThat(json.at("/max_tokens").intValue()).isEqualTo(200);
        assertThat(json.at("/thinking/type").asText()).isEqualTo("disabled");
        assertThat(json.at("/stream").asText()).isEqualTo("false");
        assertThat(call.inputUpperBound()).isEqualTo(3);
        assertThat(DeepSeekProtocol.estimateInputTokens(request)).isEqualTo(
                DeepSeekConstants.SUMMARY_PROMPT.getBytes(StandardCharsets.UTF_8).length
                        + 10L + DeepSeekConstants.MESSAGE_OVERHEAD_TOKENS);
    }

    // 使用模拟回包验证编号隔离、扩展字段兼容、正文提取与按 Token 扣点。
    @Test
    void mapsSummaryReceipt() throws IOException {
        var response = DeepSeekProtocol.parse(RESPONSE.replace("BILLING", "会议结束").getBytes(StandardCharsets.UTF_8));
        assertThat(response.id()).isEqualTo("remote-id");
        var result = DeepSeekProtocol.toResult("local-id", ROUTE_SUMMARY, response);
        assertThat(result.result()).isEqualTo("摘要结果: 会议结束");
        assertThat(result.receipt()).isEqualTo(new ReceiptDTO("local-id", ReceiptDTO.Outcome.SUCCESS, 80L, 30L));
        assertThat(pricing.calculateCharge(pricing.current(ROUTE_SUMMARY), result.receipt())).isEqualTo(140);
    }

    // 分类固定输出上限，保留真实用量但仍按次扣点。
    @Test
    void mapsClassificationReceipt() throws IOException {
        var call = pricing.validateAndNormalize(ROUTE_CLASSIFY, new ParametersDTO("开发票", null));
        var request = DeepSeekProtocol.request(DeepSeekConstants.DEFAULT_MODEL, call);
        assertThat(request.maxTokens()).isEqualTo(DeepSeekConstants.CLASSIFY_OUTPUT_LIMIT);
        var result = DeepSeekProtocol.toResult("local-id", ROUTE_CLASSIFY,
                DeepSeekProtocol.parse(RESPONSE.getBytes(StandardCharsets.UTF_8)));
        assertThat(result.result()).isEqualTo("分类结果: BILLING");
        assertThat(result.receipt().inputTokens()).isEqualTo(80L);
        assertThat(pricing.calculateCharge(pricing.current(ROUTE_CLASSIFY), result.receipt())).isEqualTo(5);
    }

    // 不完整、非法或语义异常的回复不能生成可结算回执。
    @ParameterizedTest
    @ValueSource(strings = {"{}", "null", "length", "UNKNOWN", " ", "missing_usage", "negative", "inconsistent"})
    void rejectsInvalidResponse(String problem) throws IOException {
        String json = switch (problem) {
            case "{}", "null" -> problem;
            case "length" -> RESPONSE.replace("stop", problem);
            case "missing_usage" -> RESPONSE.replace("usage", problem);
            case "negative" -> RESPONSE.replace(":80", ":-80");
            case "inconsistent" -> RESPONSE.replace(":110", ":111");
            default -> RESPONSE.replace("BILLING", problem);
        };
        var response = DeepSeekProtocol.parse(json.getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> DeepSeekProtocol.toResult("local-id", ROUTE_CLASSIFY, response))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 缓存字段的异常与内部点数结算隔离。
    @ParameterizedTest
    @ValueSource(strings = {"20.5", "\"20\"", "null", "-1", "9223372036854775808", "true", "{}"})
    void ignoresInvalidCache(String value) throws IOException {
        var response = DeepSeekProtocol.parse(RESPONSE.replace(":20}", ":" + value + "}").getBytes(StandardCharsets.UTF_8));
        assertThat(DeepSeekProtocol.optionalCount(response.usage().cacheHit())).isNull();
        var result = DeepSeekProtocol.toResult("local", ROUTE_SUMMARY, response);
        assertThat(pricing.calculateCharge(pricing.current(ROUTE_SUMMARY), result.receipt())).isEqualTo(140);
    }

    // 禁止将小数和字符串静默转换成可扣费的整数用量。
    @ParameterizedTest
    @ValueSource(strings = {"80.5", "\"80\""})
    void rejectsCoercedTokens(String value) {
        byte[] json = RESPONSE.replace(":80", ":" + value).getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> DeepSeekProtocol.parse(json)).isInstanceOf(IOException.class);
    }
}
