package com.quotax.pojo.vo;

import java.time.LocalDate;
import java.util.List;

public record BudgetExecutionVO(LocalDate startDate, LocalDate endDate, String appId,
                                int enabledDays, String plannedCny, BudgetPeriodVO estimated,
                                BudgetPeriodVO confirmed, List<BudgetExecutionDayVO> days) {}
