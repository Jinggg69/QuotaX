package com.quotax.pojo.dto;

public record OverdueCallDTO(
        String requestId,
        String providerRequestId,
        String reserveLedgerId,
        String status
) {}
