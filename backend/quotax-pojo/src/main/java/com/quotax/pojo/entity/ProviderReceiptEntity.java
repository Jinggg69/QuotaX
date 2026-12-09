package com.quotax.pojo.entity;

import java.time.Instant;

public record ProviderReceiptEntity(
        String id,
        String providerRequestId,
        String requestId,
        String outcome,
        Long inputTokens,
        Long outputTokens,
        String resultText,
        String reason,
        Instant receivedAt
) {}
