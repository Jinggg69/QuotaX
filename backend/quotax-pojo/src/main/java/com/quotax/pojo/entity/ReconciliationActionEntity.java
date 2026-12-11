package com.quotax.pojo.entity;

import java.time.Instant;

public record ReconciliationActionEntity(
        String id,
        String diffId,
        String operationId,
        String actionType,
        String operatorName,
        String reason,
        String beforeStatus,
        String afterStatus,
        Long originalCalculatedPoints,
        Long approvedChargedPoints,
        Long capDiffPoints,
        String settlementLedgerId,
        Instant createdAt
) {}
