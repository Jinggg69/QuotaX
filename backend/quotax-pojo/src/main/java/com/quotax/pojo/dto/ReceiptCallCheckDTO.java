package com.quotax.pojo.dto;

import java.time.LocalDate;

public record ReceiptCallCheckDTO(
        String requestId,
        String receiptId,
        String receiptOutcome,
        String callStatus,
        LocalDate bookDay
) {}
