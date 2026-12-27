package com.quotax.pojo.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

public record ProviderBillLineEntity(LocalDate billDay, String modelName, BigDecimal billedCny, BigDecimal billedInput,
        BigDecimal billedOutput, long settled, long pending, long incomplete, BigDecimal estimatedCny,
        BigDecimal localInput, BigDecimal localOutput, String reviewedBy, String reason, Instant reviewedAt) {}
