package com.quotax.pojo.vo;

public record CallVO(
        String requestId, String idempotencyKey, CallVO.Status status, String reservedPoints,
        String chargedPoints, Long inputTokens, Long outputTokens,
        String settlementLedgerId, String result, String reason
) {
    public enum Status { RESERVED, IN_FLIGHT, PENDING_REVIEW, SETTLED, RELEASED }
}
