package com.quotax.provider;

import java.util.Optional;

import com.quotax.gateway.CallService;

/** The receipt is issued by the provider adapter, rather than supplied by the caller. */
public interface ProviderGateway {
    enum Outcome { PROCESSING, SUCCESS, FREE_FAILURE }
    record Receipt(String providerRequestId, Outcome outcome, Long inputTokens, Long outputTokens) {}

    Optional<Receipt> findReceipt(String providerRequestId);

    Receipt invoke(String providerRequestId, String routeCode, CallService.Parameters parameters);
}
