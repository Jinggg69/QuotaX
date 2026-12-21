package com.quotax.pojo.vo;

public record CallEstimateVO(long estimatedInputTokens, long maxOutputTokens, String reservedPoints,
                             String availablePoints, String shortfallPoints, Long affordableMaxOutputTokens,
                             String estimatedCny) {}
