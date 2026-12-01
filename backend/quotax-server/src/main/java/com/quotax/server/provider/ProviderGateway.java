package com.quotax.server.provider;

import java.util.Optional;

import com.quotax.pojo.dto.ParametersDTO;
import com.quotax.pojo.dto.ReceiptDTO;

/** The receipt is issued by the provider adapter, rather than supplied by the caller. */
public interface ProviderGateway {
    // 按上游请求编号查询可用的调用回执。
    Optional<ReceiptDTO> findReceipt(String providerRequestId);

    // 按路由和参数发起上游调用并返回回执。
    ReceiptDTO invoke(String providerRequestId, String routeCode, ParametersDTO parameters);
}
