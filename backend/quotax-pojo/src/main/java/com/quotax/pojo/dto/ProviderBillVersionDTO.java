package com.quotax.pojo.dto;

import java.time.LocalDate;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record ProviderBillVersionDTO(@NotNull LocalDate date, @Positive int version) {}
