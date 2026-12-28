package com.quotax.pojo.vo;

import java.util.List;

public record CostBudgetHistoryVO(List<CostBudgetChangeVO> records, Integer nextVersion) {}
