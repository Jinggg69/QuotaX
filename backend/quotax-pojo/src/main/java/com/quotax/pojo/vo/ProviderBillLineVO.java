package com.quotax.pojo.vo;

import java.time.Instant;
import java.util.List;

import com.quotax.common.ProviderBillConstants.Difference;
import com.quotax.common.ProviderBillConstants.Status;

public record ProviderBillLineVO(String modelName, Status status, List<Difference> differences,
        String billedCny, String billedInput, String billedOutput, long settled, long pending, long incomplete,
        String estimatedCny, String localInput, String localOutput, String deltaCny, String confirmedCny,
        String reviewedBy, String reason, Instant reviewedAt) {}
