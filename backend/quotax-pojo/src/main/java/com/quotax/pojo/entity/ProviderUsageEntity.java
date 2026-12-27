package com.quotax.pojo.entity;

import java.math.BigDecimal;

public record ProviderUsageEntity(String modelName, long settled, long pending, long incomplete,
                                  BigDecimal estimatedCny, BigDecimal inputTokens, BigDecimal outputTokens) {}
