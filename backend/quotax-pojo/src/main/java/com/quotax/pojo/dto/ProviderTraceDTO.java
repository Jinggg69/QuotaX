package com.quotax.pojo.dto;

import java.time.Instant;

public record ProviderTraceDTO(String responseId, String model, String finishReason, long latencyMs,
                               Long cacheHit, Long cacheMiss, Instant generatedAt) {}
