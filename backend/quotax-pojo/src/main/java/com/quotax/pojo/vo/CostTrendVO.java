package com.quotax.pojo.vo;

import java.time.LocalDate;

public record CostTrendVO(LocalDate date, CostMetricsVO metrics) {}
