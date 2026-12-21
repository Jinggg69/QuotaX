package com.quotax.pojo.dto;

public record ProviderResultDTO(ReceiptDTO receipt, String result, String reason, ProviderTraceDTO trace) {
    // 构造无需远端追踪信息的本地或人工核验结果。
    public ProviderResultDTO(ReceiptDTO receipt, String result, String reason) {
        this(receipt, result, reason, null);
    }
}
