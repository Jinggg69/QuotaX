package com.quotax.pojo.dto;

import com.quotax.common.ProviderBillConstants;
import jakarta.validation.constraints.*;

public record ProviderBillReviewDTO(
        @Positive int version,
        @NotNull @Pattern(regexp = ProviderBillConstants.MODEL) String modelName,
        @NotBlank @Size(max = ProviderBillConstants.MAX_REASON) String reason) {}
