package com.quotax.pojo.entity;

import java.math.BigDecimal;

import com.quotax.common.CostBudgetConstants.Dimension;

public record CostAlertSourceEntity(Dimension dimension, int rank, String key, String displayName,
                                    Long calls, BigDecimal amount) {}
