package com.quotax.pojo.entity;

import java.time.Instant;
import java.time.LocalDate;

public record ProviderBillEntity(LocalDate billDay, int version, String operation,
                                 String operatorName, Instant createdAt) {}
