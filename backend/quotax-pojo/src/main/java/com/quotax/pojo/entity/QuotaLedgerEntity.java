package com.quotax.pojo.entity;

import java.time.Instant;
import java.time.LocalDate;

public record QuotaLedgerEntity(
        String id, int accountId, String appId, String reference, String action,
        String operatorName, String reason, Long grantPoints,
        long beforeAvailable, long beforeHeld, long beforeVersion,
        long afterAvailable, long afterHeld, long afterVersion,
        long chargedPoints, Instant bookedAt, LocalDate bookDay
) {}
