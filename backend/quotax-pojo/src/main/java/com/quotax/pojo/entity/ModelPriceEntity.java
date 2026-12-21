package com.quotax.pojo.entity;

import java.math.BigDecimal;
import java.time.LocalDate;

public record ModelPriceEntity(String modelName, LocalDate effectiveDate,
        BigDecimal offHit, BigDecimal offMiss, BigDecimal offOutput,
        BigDecimal peakHit, BigDecimal peakMiss, BigDecimal peakOutput, String source) {}
