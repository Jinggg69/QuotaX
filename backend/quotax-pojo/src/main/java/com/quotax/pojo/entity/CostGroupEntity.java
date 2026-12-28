package com.quotax.pojo.entity;

import java.math.BigDecimal;

public record CostGroupEntity(String key, String displayName, long estimated, BigDecimal estimatedCny) {}
