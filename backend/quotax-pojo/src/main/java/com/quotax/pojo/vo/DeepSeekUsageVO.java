package com.quotax.pojo.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

public record DeepSeekUsageVO(
        @JsonProperty("prompt_tokens") Long promptTokens,
        @JsonProperty("completion_tokens") Long completionTokens,
        @JsonProperty("total_tokens") Long totalTokens,
        @JsonProperty("prompt_cache_hit_tokens") Object cacheHit,
        @JsonProperty("prompt_cache_miss_tokens") Object cacheMiss) {}
