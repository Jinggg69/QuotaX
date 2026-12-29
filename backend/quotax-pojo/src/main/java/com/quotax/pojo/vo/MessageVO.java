package com.quotax.pojo.vo;

import java.time.Instant;
import java.time.LocalDate;

import com.quotax.common.CostBudgetConstants.Basis;
import com.quotax.common.CostBudgetConstants.Level;
import com.quotax.common.MessageConstants.Event;
import com.quotax.common.MessageConstants.Status;

public record MessageVO(String id, Event event, Status status, int attempts, String lastError,
                        Instant nextAttemptAt, int retryCount, String retriedBy, Instant retriedAt,
                        Instant createdAt, Instant updatedAt, LocalDate date, Basis basis,
                        Level level, Integer thresholdPercent, String appId, String appName) {}
