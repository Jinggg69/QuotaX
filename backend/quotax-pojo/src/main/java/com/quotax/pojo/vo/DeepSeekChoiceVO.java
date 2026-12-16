package com.quotax.pojo.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

public record DeepSeekChoiceVO(
        @JsonProperty("finish_reason") String finishReason, DeepSeekMessageVO message) {}
