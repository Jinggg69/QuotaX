package com.quotax.pojo.vo;

import java.util.List;

public record ProviderBillBatchRecheckVO(int updatedCount, int unchangedCount, List<ProviderBillSummaryVO> bills) {}
