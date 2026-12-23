package com.quotax.pojo.vo;

import java.time.LocalDate;
import java.util.List;

public record OverviewVO(LocalDate today, long callsToday, long pending, List<SpendingVO> spending,
                         List<UsageVO> recent) {}
