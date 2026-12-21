package com.quotax.pojo.vo;

import java.time.LocalDate;

public record ModelPriceVO(String modelName, LocalDate effectiveDate, String offHit, String offMiss,
        String offOutput, String peakHit, String peakMiss, String peakOutput, String source) {}
