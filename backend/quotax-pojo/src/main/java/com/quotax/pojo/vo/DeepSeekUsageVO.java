package com.quotax.pojo.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

public record DeepSeekUsageVO(
        @JsonProperty("prompt_tokens") Long promptTokens,
        @JsonProperty("completion_tokens") Long completionTokens,
        @JsonProperty("total_tokens") Long totalTokens) {}
