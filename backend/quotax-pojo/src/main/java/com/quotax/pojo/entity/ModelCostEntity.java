package com.quotax.pojo.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

public record ModelCostEntity(String requestId, Long cacheHit, Long cacheMiss, Instant generatedAt,
        LocalDate priceVersion, String periodName, BigDecimal hitPrice, BigDecimal missPrice,
        BigDecimal outputPrice, String source, BigDecimal amount) {}
