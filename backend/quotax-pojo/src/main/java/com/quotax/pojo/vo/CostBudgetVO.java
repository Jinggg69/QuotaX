package com.quotax.pojo.vo;

import java.time.Instant;
import java.time.LocalDate;

public record CostBudgetVO(int version, LocalDate effectiveDay, String dailyCny, int warningPercent,
                           boolean enabled, String operatorName, Instant updatedAt) {}
