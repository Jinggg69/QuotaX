package com.quotax.pojo.vo;

import com.quotax.common.CostBudgetConstants.Level;

public record BudgetUsageVO(String amountCny, String usedPercent, String remainingCny, Level level) {}
