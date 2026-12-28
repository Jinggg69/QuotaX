package com.quotax.pojo.vo;

import java.util.List;

public record CostAlertDetailVO(CostAlertVO alert, String thresholdCny, String overBudgetCny, String resolutionNote,
                                List<CostAlertSourceVO> applications, List<CostAlertSourceVO> models) {}
