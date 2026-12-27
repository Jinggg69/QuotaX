package com.quotax.pojo.vo;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record ProviderBillVO(String provider, String currency, LocalDate date, int version, String operation,
        String operatorName, Instant createdAt, int openCount, String billedCny, String confirmedCny,
        List<ProviderBillLineVO> lines) {}
