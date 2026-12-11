package com.quotax.pojo.dto;

import java.time.LocalDate;

public record AppDayTotalDTO(
        LocalDate bookDay, String appId, long count, long inputTokens, long outputTokens, long chargedPoints
) {}
