package com.quotax.pojo.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record DemoCallDTO(
        @NotBlank String appId, @NotBlank String requestKey, @NotBlank String routeCode,
        @NotNull DemoCallDTO.Scenario scenario, @NotNull ParametersDTO parameters
) {
    public enum Scenario { SUCCESS, FREE_FAILURE, TIMEOUT_RECOVERY, OVER_CAP }
}
