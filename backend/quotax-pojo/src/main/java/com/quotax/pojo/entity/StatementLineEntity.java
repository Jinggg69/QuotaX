package com.quotax.pojo.entity;

import java.time.Instant;
import java.time.LocalDate;

public record StatementLineEntity(
        String ledgerId,
        LocalDate bookDay,
        String appId,
        String requestId,
        String providerReceiptId,
        String routeCode,
        Long inputTokens,
        Long outputTokens,
        long chargedPoints,
        Instant calledAt,
        Instant bookedAt
) {}
