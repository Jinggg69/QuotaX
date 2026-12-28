package com.quotax.pojo.entity;

import java.math.BigDecimal;
import java.time.LocalDate;

public record ProviderUsageEntity(LocalDate billDay, String modelName, long settled, long pending, long incomplete,
                                  BigDecimal estimatedCny, BigDecimal inputTokens, BigDecimal outputTokens) {}
