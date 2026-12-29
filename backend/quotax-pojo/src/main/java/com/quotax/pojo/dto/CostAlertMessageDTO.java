package com.quotax.pojo.dto;

import java.time.Instant;
import java.time.LocalDate;

import com.quotax.common.CostBudgetConstants.Basis;
import com.quotax.common.CostBudgetConstants.Level;
import com.quotax.common.MessageConstants.Event;

public record CostAlertMessageDTO(String id, Event event, LocalDate date, String appId, int budgetVersion,
                                  Basis basis, Level level, int thresholdPercent, String dailyCny,
                                  String amountCny, Integer billVersion, Instant triggeredAt) {}
