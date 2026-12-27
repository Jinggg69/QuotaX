package com.quotax.pojo.vo;

import java.time.LocalDate;

public record ProviderBillSummaryVO(LocalDate date, int version, int openCount,
                                    String billedCny, String confirmedCny) {}
