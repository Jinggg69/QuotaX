package com.quotax.pojo.entity;

import java.time.Instant;
import java.time.LocalDate;

public record ReconciliationDiffEntity(
        String id,
        String dedupKey,
        String rule,
        String status,
        String requestId,
        LocalDate bookDay,
        String expectedValue,
        String actualValue,
        String evidenceIds,
        long scanCount,
        Instant firstSeenAt,
        Instant lastSeenAt,
        Instant resolvedAt,
        Instant updatedAt
) {}
