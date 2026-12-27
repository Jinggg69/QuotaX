package com.quotax.pojo.entity;

import java.time.LocalDate;

import com.quotax.common.CostBudgetConstants.Basis;

public record CostAlertThresholdEntity(LocalDate day, int version, Basis basis, int threshold) {}
