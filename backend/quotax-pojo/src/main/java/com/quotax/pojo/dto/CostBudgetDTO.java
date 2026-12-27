package com.quotax.pojo.dto;

import com.quotax.common.CostBudgetConstants;
import jakarta.validation.constraints.*;

public record CostBudgetDTO(
        @NotNull @PositiveOrZero Integer version,
        @NotNull @Pattern(regexp = CostBudgetConstants.AMOUNT) @DecimalMin(value = "0", inclusive = false) String dailyCny,
        @NotNull @Min(1) @Max(CostBudgetConstants.LIMIT_PERCENT - 1) Integer warningPercent,
        @NotNull Boolean enabled) {}
