package com.quotax.pojo.vo;

import java.util.List;

public record CostReportVO(CostSummaryVO summary, List<ModelCostVO> records, int pageSize) {}
