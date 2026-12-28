package com.quotax.pojo.entity;

import java.math.BigDecimal;
import java.time.LocalDate;

public record BudgetEstimateEntity(LocalDate day, String appId, BigDecimal amount) {}
