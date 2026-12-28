package com.quotax.pojo.dto;

import java.util.List;

import com.quotax.common.ProviderBillConstants;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ProviderBillBatchRecheckDTO(
        @NotEmpty @Size(max = ProviderBillConstants.MAX_BATCH_DAYS)
        List<@NotNull @Valid ProviderBillVersionDTO> bills) {}
