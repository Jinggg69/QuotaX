package com.quotax.server.provider;

import java.util.Optional;

import com.quotax.pojo.dto.DemoCallDTO;
import com.quotax.pojo.dto.EstimatedUsageDTO;
import com.quotax.pojo.dto.ParametersDTO;
import com.quotax.pojo.dto.ProviderResultDTO;
import com.quotax.pojo.dto.ReceiptDTO;
import com.quotax.pojo.dto.ValidatedCallDTO;

/** The receipt is issued by the provider adapter, rather than supplied by the caller. */
public interface ProviderGateway {
    // 返回预占时需要记录的上游类型。
    String providerType();

    // 返回配置的模型名，本地模拟无模型名。
    default String modelName() {
        return null;
    }

    // 默认按校验后的输入上界和输出限制估算，不派发请求。
    default EstimatedUsageDTO estimateUsage(ValidatedCallDTO call) {
        return new EstimatedUsageDTO(call.inputUpperBound(), call.outputLimit());
    }

    // 仅允许显式支持模拟场景的上游接收管理台演示请求。
    default boolean supportsDemoScenarios() {
        return false;
    }

    // 按上游请求编号查询可用的调用回执。
    Optional<ReceiptDTO> findReceipt(String providerRequestId);

    // 按路由和参数发起上游调用并返回回执。
    default ReceiptDTO invoke(String providerRequestId, String routeCode, ParametersDTO parameters) {
        return invokeWithResult(providerRequestId, routeCode, parameters, null).receipt();
    }

    // 按上游请求编号查询包含回执与业务结果的完整记录。
    default Optional<ProviderResultDTO> findResult(String providerRequestId) {
        return findReceipt(providerRequestId).map(receipt -> new ProviderResultDTO(receipt, null, null));
    }

    // 按路由、参数与可选演示场景发起上游调用，返回回执和业务结果。
    ProviderResultDTO invokeWithResult(String providerRequestId, String routeCode,
                                       ParametersDTO parameters, DemoCallDTO.Scenario scenario);
}
