package com.quotax.server.provider;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import com.quotax.common.ApiErrorCodes;
import com.quotax.common.GatewayConstants;
import com.quotax.pojo.dto.DemoCallDTO;
import com.quotax.pojo.dto.ParametersDTO;
import com.quotax.pojo.dto.ProviderResultDTO;
import com.quotax.pojo.dto.ReceiptDTO;
import com.quotax.server.web.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "quotax.provider.type", havingValue = GatewayConstants.MOCK_PROVIDER, matchIfMissing = true)
public class MockProviderGateway implements ProviderGateway {
    private static final int EXCERPT_MAX_CODE_POINTS = 40;

    private final Map<String, ProviderResultDTO> results = new ConcurrentHashMap<>();
    private final AtomicLong invocationCount = new AtomicLong();

    // 标记本地模拟调用，便于切换供应商后识别历史记录。
    @Override
    public String providerType() {
        return GatewayConstants.MOCK_PROVIDER;
    }

    // 允许管理台使用本地模拟场景。
    @Override
    public boolean supportsDemoScenarios() {
        return true;
    }

    // 按上游请求编号查询已生成的可信回执。
    @Override
    public Optional<ReceiptDTO> findReceipt(String providerRequestId) {
        return Optional.ofNullable(results.get(providerRequestId)).map(ProviderResultDTO::receipt);
    }

    // 按上游请求编号查询已生成的完整调用结果与回执。
    @Override
    public Optional<ProviderResultDTO> findResult(String providerRequestId) {
        return Optional.ofNullable(results.get(providerRequestId));
    }

    // 以默认成功场景发起模拟上游调用并返回可信回执。
    @Override
    public ReceiptDTO invoke(String providerRequestId, String routeCode, ParametersDTO parameters) {
        return invokeWithResult(providerRequestId, routeCode, parameters, DemoCallDTO.Scenario.SUCCESS).receipt();
    }

    // 按路由与演示场景执行模拟上游调用，支持幂等回执存储与异常模拟。
    @Override
    public ProviderResultDTO invokeWithResult(String providerRequestId, String routeCode,
                                              ParametersDTO parameters, DemoCallDTO.Scenario scenario) {
        ProviderResultDTO existing = results.get(providerRequestId);
        if (existing != null) {
            return existing;
        }
        invocationCount.incrementAndGet();
        DemoCallDTO.Scenario effective = scenario == null ? DemoCallDTO.Scenario.SUCCESS : scenario;

        if (effective == DemoCallDTO.Scenario.FREE_FAILURE) {
            ProviderResultDTO failure = new ProviderResultDTO(
                    new ReceiptDTO(providerRequestId, ReceiptDTO.Outcome.FREE_FAILURE, null, null),
                    null,
                    "模拟上游确认执行失败且无需扣费");
            results.putIfAbsent(providerRequestId, failure);
            return results.get(providerRequestId);
        }

        if (effective == DemoCallDTO.Scenario.TIMEOUT_RECOVERY) {
            ProviderResultDTO eventualSuccess = buildSuccessResult(providerRequestId, routeCode, parameters, false);
            results.putIfAbsent(providerRequestId, eventualSuccess);
            throw new ProviderTimeoutException("模拟上游调用超时，结果待后台核验");
        }

        boolean overCap = effective == DemoCallDTO.Scenario.OVER_CAP;
        if (overCap && !GatewayConstants.ROUTE_SUMMARY.equals(routeCode)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ApiErrorCodes.INVALID_REQUEST,
                    "当前路由不支持费用超预占演示场景");
        }
        ProviderResultDTO computed = buildSuccessResult(providerRequestId, routeCode, parameters, overCap);
        results.putIfAbsent(providerRequestId, computed);
        return results.get(providerRequestId);
    }

    // 返回模拟上游累计被实际派发执行的次数，便于测试校验去重效果。
    public long invocationCount() {
        return invocationCount.get();
    }

    // 手动写入或覆盖指定上游请求编号的模拟结果，便于异常恢复测试。
    public void putResult(String providerRequestId, ProviderResultDTO result) {
        results.put(providerRequestId, result);
    }

    // 清空内存中的模拟回执与调用计数。
    public void reset() {
        results.clear();
        invocationCount.set(0L);
    }

    // 根据路由和参数构造确定性的成功回执和模拟业务结果。
    private static ProviderResultDTO buildSuccessResult(String providerRequestId, String routeCode,
                                                        ParametersDTO parameters, boolean overCap) {
        String normalizedText = parameters.text().strip();
        if (GatewayConstants.ROUTE_SUMMARY.equals(routeCode)) {
            long inputUpperBound = normalizedText.codePointCount(0, normalizedText.length());
            long outputLimit = parameters.maxOutputTokens();
            long inputTokens;
            long outputTokens;
            if (overCap) {
                inputTokens = Math.addExact(inputUpperBound, 1L);
                outputTokens = Math.addExact(outputLimit, 2L);
            } else {
                inputTokens = Math.max(1L, Math.min(inputUpperBound, Math.round(inputUpperBound * 0.8)));
                outputTokens = Math.max(1L, Math.min(outputLimit, Math.round(outputLimit * 0.5)));
            }
            String result = "摘要结果: " + excerpt(normalizedText);
            return new ProviderResultDTO(
                    new ReceiptDTO(providerRequestId, ReceiptDTO.Outcome.SUCCESS, inputTokens, outputTokens),
                    result,
                    null);
        }
        if (GatewayConstants.ROUTE_CLASSIFY.equals(routeCode)) {
            String category = classifyCategory(normalizedText);
            return new ProviderResultDTO(
                    new ReceiptDTO(providerRequestId, ReceiptDTO.Outcome.SUCCESS, null, null),
                    "分类结果: " + category,
                    null);
        }
        throw new ApiException(HttpStatus.NOT_FOUND, ApiErrorCodes.ROUTE_NOT_FOUND, "未找到该调用路由");
    }

    // 按码点安全截取文本摘要片段。
    private static String excerpt(String text) {
        int total = text.codePointCount(0, text.length());
        if (total <= EXCERPT_MAX_CODE_POINTS) {
            return text;
        }
        int endIndex = text.offsetByCodePoints(0, EXCERPT_MAX_CODE_POINTS);
        return text.substring(0, endIndex) + "...";
    }

    // 根据关键词返回确定性的模拟分类标签。
    private static String classifyCategory(String text) {
        if (text.contains("工单") || text.contains("投诉") || text.contains("客服")) {
            return "SUPPORT_TICKET";
        }
        if (text.contains("会议") || text.contains("纪要")) {
            return "MEETING_NOTES";
        }
        if (text.contains("账单") || text.contains("发票") || text.contains("费用")) {
            return "BILLING";
        }
        return "GENERAL";
    }
}
