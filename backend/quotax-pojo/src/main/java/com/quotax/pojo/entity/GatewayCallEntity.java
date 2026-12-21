package com.quotax.pojo.entity;

import java.time.Instant;

public record GatewayCallEntity(
        String requestId,
        String appId,
        String idempotencyKey,
        String routeCode,
        String requestFingerprint,
        String pricingVersion,
        String pricingMode,
        long fixedPoints,
        long pointsPerInputToken,
        long pointsPerOutputToken,
        long reservedPoints,
        Long chargedPoints,
        Long calculatedPoints,
        Long inputTokens,
        Long outputTokens,
        String providerRequestId,
        String status,
        String reserveLedgerId,
        String settlementLedgerId,
        String resultText,
        String reason,
        Instant createdAt,
        Instant updatedAt,
        Instant nextCheckAt,
        Instant settledAt,
        String providerType,
        String modelName,
        String upstreamResponseId,
        String upstreamModel,
        String finishReason,
        Long latencyMs
) {}
