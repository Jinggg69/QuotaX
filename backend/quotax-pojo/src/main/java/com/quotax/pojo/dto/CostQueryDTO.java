package com.quotax.pojo.dto;

import java.time.Instant;

public record CostQueryDTO(Instant start, Instant end, String appId, String modelName, long offset) {}
