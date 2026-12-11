package com.quotax.pojo.dto;

import java.time.LocalDate;

public record CallLedgerCheckDTO(
        String requestId,
        String callStatus,
        long reservedPoints,
        Long callChargedPoints,
        Long callCalculatedPoints,
        String settleLedgerId,
        Long settleChargedPoints,
        LocalDate settleBookDay,
        String releaseLedgerId,
        String receiptId,
        String receiptOutcome
) {}
