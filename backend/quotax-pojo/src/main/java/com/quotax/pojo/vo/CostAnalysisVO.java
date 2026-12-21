package com.quotax.pojo.vo;

import java.util.List;

public record CostAnalysisVO(CostMetricsVO summary, List<CostTrendVO> trend,
                             List<CostShareVO> applications, List<CostShareVO> models) {}
