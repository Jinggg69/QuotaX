package com.quotax.pojo.dto;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonCreator;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

public record RetryMessageDTO(@NotNull @PositiveOrZero Integer retryCount) {
    // 只接受列表返回的整数重试次数，避免小数截断后误触重发。
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    static RetryMessageDTO fromJson(Map<String, Object> fields) {
        if (fields.size() != 1) throw new IllegalArgumentException("重试字段无效");
        return new RetryMessageDTO(fields.get("retryCount") instanceof Integer count ? count : null);
    }
}
