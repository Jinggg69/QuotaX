package com.quotax.pojo.vo;

import java.time.Instant;

public record BillLineVO(
        String appId, String requestId, String callLedgerId, String providerReceiptId,
        Instant calledAt, String chargedPoints
) {}
