package com.quotax.pojo.vo;

import java.time.Instant;
import java.time.LocalDate;

public record LedgerEntryVO(
        String id, String reference, String action, BalanceVO before, BalanceVO after,
        String chargedPoints, Instant bookedAt, LocalDate bookDay
) {}
