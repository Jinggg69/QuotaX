package com.quotax.pojo.dto;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.quotax.common.CostBudgetConstants;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ResolveCostAlertDTO(@NotBlank @Size(max = CostBudgetConstants.MAX_NOTE) String note) {

    // 处置说明须由运营明确填写，禁止将数字和布尔值自动转成说明。
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    static ResolveCostAlertDTO fromJson(Map<String, Object> fields) {
        return new ResolveCostAlertDTO(fields.get("note") instanceof String note ? note : null);
    }
}
