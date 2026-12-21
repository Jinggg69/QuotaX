package com.quotax.pojo.vo;

import java.time.Instant;
import java.time.LocalDate;

public record ModelCostVO(String requestId, String appId, String modelName, String upstreamModel,
        Instant calledAt, String status, String chargedPoints, Long inputTokens, Long outputTokens,
        Long cacheHit, Long cacheMiss, Instant generatedAt, LocalDate priceVersion, String periodName,
        String hitPrice, String missPrice, String outputPrice, String source, String estimatedCny) {}
