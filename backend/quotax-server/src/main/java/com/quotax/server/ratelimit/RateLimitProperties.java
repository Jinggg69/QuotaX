package com.quotax.server.ratelimit;

import com.quotax.common.RateLimitConstants;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("quotax.rate-limit")
public record RateLimitProperties(
        boolean enabled,
        @Min(1) @Max(RateLimitConstants.MAX_CAPACITY) int capacity,
        @Min(1) @Max(RateLimitConstants.MAX_REFILL_INTERVAL_MS) int refillIntervalMs) {}
