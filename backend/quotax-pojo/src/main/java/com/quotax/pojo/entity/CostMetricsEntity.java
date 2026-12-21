package com.quotax.pojo.entity;

import java.math.BigDecimal;
import java.time.LocalDate;

public record CostMetricsEntity(LocalDate day, long total, long estimated, long missing, long pending,
                                BigDecimal estimatedCny, BigDecimal chargedPoints, BigDecimal inputTokens,
                                BigDecimal outputTokens, BigDecimal cacheHitTokens, BigDecimal cacheInputTokens) {}
