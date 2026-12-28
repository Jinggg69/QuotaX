package com.quotax.pojo.vo;

public record BudgetPeriodVO(int comparedDays, String budgetCny, String amountCny, String usedPercent,
                             int overBudgetDays, String overBudgetCny) {}
