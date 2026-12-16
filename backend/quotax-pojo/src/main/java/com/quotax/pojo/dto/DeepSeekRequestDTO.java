package com.quotax.pojo.dto;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonProperty;

public record DeepSeekRequestDTO(
        String model, List<DeepSeekMessageDTO> messages,
        @JsonProperty("max_tokens") int maxTokens,
        Map<String, String> thinking, boolean stream) {}
