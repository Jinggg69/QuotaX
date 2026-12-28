package com.quotax.pojo.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

public record CostBudgetEntity(int version, LocalDate effectiveDay, BigDecimal dailyCny, int warningPercent,
                               boolean enabled, String operatorName, Instant updatedAt, String appId) {}
