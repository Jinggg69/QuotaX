package com.quotax.pojo.dto;

public record ReservationQuoteDTO(SnapshotDTO price, EstimatedUsageDTO usage, long reservedPoints) {}
