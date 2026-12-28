package com.quotax.pojo.vo;

import java.time.LocalDate;

public record BudgetReportVO(LocalDate date, CostBudgetVO budget, BudgetUsageVO estimated, BudgetUsageVO confirmed,
                             long estimatedCount, long missingCount, long pendingCount, Integer billVersion,
                             boolean monitoringEnabled, boolean autoScanEnabled, String appId) {}
