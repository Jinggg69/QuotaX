package com.quotax.pojo.dto;

import com.quotax.common.QuotaConstants;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record GrantDTO(
        @NotBlank @Size(max = 128) String operationId,
        @NotBlank @Pattern(regexp = QuotaConstants.GRANT_POINTS_PATTERN) String points,
        @NotBlank @Size(max = 255) String reason
) {}
