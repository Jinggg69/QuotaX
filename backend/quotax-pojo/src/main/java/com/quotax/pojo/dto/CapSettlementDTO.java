package com.quotax.pojo.dto;

import java.time.Instant;

public record CapSettlementDTO(
        String requestId,
        String settlementLedgerId,
        long originalCalculatedPoints,
        long approvedChargedPoints,
        long capDiffPoints,
        Instant settledAt
) {}
