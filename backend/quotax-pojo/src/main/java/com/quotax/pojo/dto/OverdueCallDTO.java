package com.quotax.pojo.dto;

public record OverdueCallDTO(
        String requestId,
        String providerRequestId,
        String reserveLedgerId,
        String status,
        String providerType,
        String upstreamResponseId
) {}
