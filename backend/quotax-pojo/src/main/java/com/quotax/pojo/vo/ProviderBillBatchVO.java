package com.quotax.pojo.vo;

import java.util.List;

public record ProviderBillBatchVO(int importedCount, int unchangedCount, List<ProviderBillSummaryVO> bills) {}
