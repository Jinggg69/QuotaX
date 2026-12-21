package com.quotax.pojo.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

public record ActionDTO(
        @NotNull ActionDTO.ActionType type, @NotBlank @Size(max = 128) String operationId,
        @NotBlank @Size(max = 255) String reason,
        @PositiveOrZero @Max(Integer.MAX_VALUE) Long inputTokens,
        @PositiveOrZero @Max(Integer.MAX_VALUE) Long outputTokens
) {
    // 创建无需补录用量的常规复核动作。
    public ActionDTO(ActionType type, String operationId, String reason) {
        this(type, operationId, reason, null, null);
    }

    public enum ActionType { RECHECK, APPROVE_CAP, REBUILD_DRAFT, CONFIRM_FREE, CONFIRM_USAGE }
}
