package com.quotax.pojo.dto;

import java.time.LocalDate;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import static com.quotax.common.ModelCostConstants.RATE_PATTERN;

public record ModelPriceDTO(
        @NotBlank String modelName, @NotNull LocalDate effectiveDate,
        @NotNull @Pattern(regexp = RATE_PATTERN) String offHit,
        @NotNull @Pattern(regexp = RATE_PATTERN) String offMiss,
        @NotNull @Pattern(regexp = RATE_PATTERN) String offOutput,
        @NotNull @Pattern(regexp = RATE_PATTERN) String peakHit,
        @NotNull @Pattern(regexp = RATE_PATTERN) String peakMiss,
        @NotNull @Pattern(regexp = RATE_PATTERN) String peakOutput,
        @NotBlank @Size(max = 128) String source) {}
