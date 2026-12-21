package com.quotax.pojo.dto;

public record ProviderTraceDTO(String responseId, String model, String finishReason, long latencyMs) {}
