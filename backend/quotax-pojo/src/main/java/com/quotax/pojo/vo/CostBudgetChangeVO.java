package com.quotax.pojo.vo;

public record CostBudgetChangeVO(CostBudgetVO budget, String previousDailyCny,
                                 Integer previousWarningPercent, Boolean previousEnabled) {}
