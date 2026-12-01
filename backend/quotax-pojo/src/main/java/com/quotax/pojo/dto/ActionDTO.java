package com.quotax.pojo.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ActionDTO(
        @NotNull ActionDTO.ActionType type, @NotBlank @Size(max = 128) String operationId,
        @NotBlank @Size(max = 255) String reason
) {
    public enum ActionType { RECHECK, APPROVE_CAP, REBUILD_DRAFT }
}
