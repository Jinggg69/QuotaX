package com.quotax.server.provider;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.quotax.common.DeepSeekConstants;
import com.quotax.common.GatewayConstants;
import com.quotax.pojo.dto.DeepSeekMessageDTO;
import com.quotax.pojo.dto.DeepSeekRequestDTO;
import com.quotax.pojo.dto.ParametersDTO;
import com.quotax.pojo.dto.ProviderResultDTO;
import com.quotax.pojo.dto.ReceiptDTO;
import com.quotax.pojo.dto.ValidatedCallDTO;
import com.quotax.pojo.vo.DeepSeekChoiceVO;
import com.quotax.pojo.vo.DeepSeekResponseVO;
import com.quotax.pojo.vo.DeepSeekUsageVO;

/** 只处理非流式报文，不持有密钥，不发起网络请求。 */
final class DeepSeekProtocol {
    private static final ObjectReader RESPONSE = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build().readerFor(DeepSeekResponseVO.class);

    // 禁止实例化协议转换工具类。
    private DeepSeekProtocol() {}

    // 使用已校验的业务参数构建非流式请求，分类输出上限由服务端控制。
    static DeepSeekRequestDTO request(String model, ValidatedCallDTO call) {
        return request(model, call.routeCode(), new ParametersDTO(call.normalizedText(), call.maxOutputTokens()));
    }

    // 预占估算和实际派发共用同一份提示词和输出限制。
    static DeepSeekRequestDTO request(String model, String route, ParametersDTO parameters) {
        String prompt = switch (route) {
            case GatewayConstants.ROUTE_SUMMARY -> DeepSeekConstants.SUMMARY_PROMPT;
            case GatewayConstants.ROUTE_CLASSIFY -> DeepSeekConstants.CLASSIFY_PROMPT;
            default -> throw new IllegalArgumentException("不支持的模型路由");
        };
        int limit = GatewayConstants.ROUTE_CLASSIFY.equals(route)
                ? DeepSeekConstants.CLASSIFY_OUTPUT_LIMIT : parameters.maxOutputTokens();
        return new DeepSeekRequestDTO(model, List.of(new DeepSeekMessageDTO("system", prompt),
                new DeepSeekMessageDTO("user", parameters.text())), limit, Map.of("type", "disabled"), false);
    }

    // 按完整消息正文的 UTF-8 字节数加格式余量估算输入，不能作为实际扣费凭证。
    static long estimateInputTokens(DeepSeekRequestDTO request) {
        return DeepSeekConstants.MESSAGE_OVERHEAD_TOKENS + request.messages().stream()
                .mapToLong(message -> message.content().getBytes(StandardCharsets.UTF_8).length).sum();
    }

    // 仅对上游响应忽略扩展字段，保留供应商编号和模型名供后续追溯。
    static DeepSeekResponseVO parse(byte[] body) throws IOException {
        return RESPONSE.readValue(body);
    }

    // 可选计量字段只接受非负整数，异常值不干扰主用量的严格反序列化。
    static Long optionalCount(Object raw) {
        if (raw instanceof Integer || raw instanceof Long) {
            long value = ((Number) raw).longValue();
            return value >= 0 ? value : null;
        }
        return null;
    }

    // 校验完成状态、内容和用量，只用本地派发编号生成可结算的成功回执。
    static ProviderResultDTO toResult(String providerRequestId, String route, DeepSeekResponseVO response) {
        if (response == null || response.id() == null || response.id().isBlank()
                || response.choices() == null || response.choices().size() != 1) {
            throw new IllegalArgumentException("模型响应缺少编号或唯一结果");
        }
        DeepSeekChoiceVO choice = response.choices().getFirst();
        if (choice == null || !"stop".equals(choice.finishReason()) || choice.message() == null
                || choice.message().content() == null || choice.message().content().isBlank()) {
            throw new IllegalArgumentException("模型回复未正常完成或正文为空");
        }
        DeepSeekUsageVO usage = response.usage();
        if (usage == null || usage.promptTokens() == null || usage.promptTokens() <= 0
                || usage.completionTokens() == null || usage.completionTokens() <= 0
                || usage.totalTokens() == null || usage.totalTokens() < usage.promptTokens()
                || usage.totalTokens() - usage.promptTokens() != usage.completionTokens()) {
            throw new IllegalArgumentException("模型回执用量缺失或不一致");
        }
        String content = choice.message().content().strip();
        String result = switch (route) {
            case GatewayConstants.ROUTE_SUMMARY -> "摘要结果: " + content;
            case GatewayConstants.ROUTE_CLASSIFY -> {
                if (!DeepSeekConstants.LABELS.contains(content)) {
                    throw new IllegalArgumentException("模型返回了无效分类标签");
                }
                yield "分类结果: " + content;
            }
            default -> throw new IllegalArgumentException("不支持的模型路由");
        };
        return new ProviderResultDTO(new ReceiptDTO(providerRequestId, ReceiptDTO.Outcome.SUCCESS,
                usage.promptTokens(), usage.completionTokens()), result, null);
    }
}
