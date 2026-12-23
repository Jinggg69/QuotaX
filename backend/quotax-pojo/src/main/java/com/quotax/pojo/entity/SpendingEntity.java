package com.quotax.pojo.entity;

import java.math.BigDecimal;
import java.time.LocalDate;

public record SpendingEntity(LocalDate bookDay, String appId, BigDecimal chargedPoints) {}
