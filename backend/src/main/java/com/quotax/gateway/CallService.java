package com.quotax.gateway;

import com.quotax.identity.CallingApplication;
import com.quotax.web.ApiException;
import org.springframework.stereotype.Service;

@Service
public class CallService {
    public record Parameters(String text, Integer maxOutputTokens) {}
    public enum Status { RESERVED, IN_FLIGHT, PENDING_REVIEW, SETTLED, RELEASED }
    public record Call(String requestId, String idempotencyKey, Status status, String reservedPoints,
                       String chargedPoints, Long inputTokens, Long outputTokens,
                       String settlementLedgerId, String result, String reason) {}

    public Call submit(CallingApplication app, String route, String requestKey, Parameters parameters) {
        // TODO: Validate route and parameters, reserve points, and invoke the provider after commit.
        throw ApiException.pending();
    }

    public Call find(CallingApplication app, String requestId) {
        // TODO: Scope lookup by app.id() and return 404 for inaccessible requests.
        throw ApiException.pending();
    }
}
