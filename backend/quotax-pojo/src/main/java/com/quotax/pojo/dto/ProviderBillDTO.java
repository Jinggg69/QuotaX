package com.quotax.pojo.dto;

import java.time.LocalDate;
import java.util.List;

import com.quotax.common.GatewayConstants;
import com.quotax.common.ProviderBillConstants;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

public record ProviderBillDTO(
        @NotNull @Pattern(regexp = GatewayConstants.DEEPSEEK_PROVIDER) String provider,
        @NotNull @Pattern(regexp = ProviderBillConstants.CURRENCY) String currency,
        @NotNull LocalDate date, @Positive Integer replacesVersion,
        @NotNull @Size(max = ProviderBillConstants.MAX_MODELS)
        List<@NotNull @Valid ProviderBillLineDTO> lines) {}
