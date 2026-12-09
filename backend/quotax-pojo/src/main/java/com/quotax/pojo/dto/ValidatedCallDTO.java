package com.quotax.pojo.dto;

public record ValidatedCallDTO(
        String routeCode,
        String normalizedText,
        Integer maxOutputTokens,
        long inputUpperBound,
        long outputLimit,
        String fingerprint
) {}
