package com.quotax.pojo.dto;

public record OverCapCallDTO(
        String requestId,
        String providerReceiptId,
        String reserveLedgerId,
        long reservedPoints,
        long calculatedPoints
) {}
