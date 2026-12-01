package com.quotax.pojo.dto;

public record ReceiptDTO(String providerRequestId, ReceiptDTO.Outcome outcome, Long inputTokens, Long outputTokens) {
    public enum Outcome { PROCESSING, SUCCESS, FREE_FAILURE }
}
