package com.quotax.pojo.entity;

import java.time.Instant;
import java.time.LocalDate;

public record DailyStatementEntity(
        LocalDate bookDay,
        String status,
        long lineCount,
        long chargedPoints,
        Instant generatedAt,
        Instant publishedAt
) {}
