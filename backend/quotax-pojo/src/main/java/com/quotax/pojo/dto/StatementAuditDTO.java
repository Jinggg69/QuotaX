package com.quotax.pojo.dto;

import java.time.LocalDate;

public record StatementAuditDTO(
        LocalDate bookDay,
        String status,
        long statementLineCount,
        long statementChargedPoints,
        long lineRowCount,
        long lineChargedPoints,
        long ledgerCount,
        long ledgerChargedPoints,
        long missingInLinesCount,
        long extraInLinesCount
) {}
