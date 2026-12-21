package com.quotax.pojo.vo;

public record CostMetricsVO(long total, long estimated, long missing, long pending, String estimatedCny,
                            String chargedPoints, String inputTokens, String outputTokens,
                            String cacheHitTokens, String cacheInputTokens, String cacheHitPercent) {}
