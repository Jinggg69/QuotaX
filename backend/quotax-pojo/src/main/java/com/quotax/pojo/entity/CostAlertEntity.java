package com.quotax.pojo.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import com.quotax.common.CostBudgetConstants.Basis;
import com.quotax.common.CostBudgetConstants.Level;

public record CostAlertEntity(String id, LocalDate costDay, int budgetVersion, Basis basis, Level level,
                              int thresholdPercent, BigDecimal amount, Integer billVersion, Instant triggeredAt) {}
