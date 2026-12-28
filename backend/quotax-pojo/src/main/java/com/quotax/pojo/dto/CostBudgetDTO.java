package com.quotax.pojo.dto;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.quotax.common.CostBudgetConstants;
import jakarta.validation.constraints.*;

public record CostBudgetDTO(
        @NotNull @PositiveOrZero Integer version,
        @NotNull @Pattern(regexp = CostBudgetConstants.AMOUNT) @DecimalMin(value = "0", inclusive = false) String dailyCny,
        @NotNull @Min(1) @Max(CostBudgetConstants.LIMIT_PERCENT - 1) Integer warningPercent,
        @NotNull Boolean enabled) {

    // 禁止将小数截成整数或将数值转为开关，金额只能使用十进制字符串。
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    static CostBudgetDTO fromJson(Map<String, Object> fields) {
        return new CostBudgetDTO(
                fields.get("version") instanceof Integer version ? version : null,
                fields.get("dailyCny") instanceof String amount ? amount : null,
                fields.get("warningPercent") instanceof Integer percent ? percent : null,
                fields.get("enabled") instanceof Boolean enabled ? enabled : null);
    }
}
