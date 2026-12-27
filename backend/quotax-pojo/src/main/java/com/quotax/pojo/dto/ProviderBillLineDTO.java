package com.quotax.pojo.dto;

import com.quotax.common.ProviderBillConstants;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record ProviderBillLineDTO(
        @NotNull @Pattern(regexp = ProviderBillConstants.MODEL) String modelName,
        @NotNull @Pattern(regexp = ProviderBillConstants.AMOUNT) String billedCny,
        @NotNull @Pattern(regexp = ProviderBillConstants.TOKENS) String inputTokens,
        @NotNull @Pattern(regexp = ProviderBillConstants.TOKENS) String outputTokens) {}
