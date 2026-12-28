package com.quotax.pojo.vo;

import java.time.Instant;
import java.time.LocalDate;

import com.quotax.common.CostBudgetConstants.Basis;
import com.quotax.common.CostBudgetConstants.Level;

public record CostAlertVO(String id, LocalDate date, int budgetVersion, Basis basis, Level level,
                          int thresholdPercent, String dailyCny, String amountCny, Integer billVersion,
                          Instant triggeredAt, String acknowledgedBy, Instant acknowledgedAt,
                          String resolvedBy, Instant resolvedAt, String appId, String appName) {}
