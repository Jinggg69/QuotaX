package com.quotax.pojo.dto;

import java.time.Instant;

public record TerminalConflictEventDTO(
        String requestId,
        String providerRequestId,
        String receiptId,
        String callStatus,
        String savedOutcome,
        String incomingOutcome,
        Long savedInputTokens,
        Long savedOutputTokens,
        Long incomingInputTokens,
        Long incomingOutputTokens,
        Instant occurredAt
) {}
