package com.quotax.billing;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.quotax.gateway.CallService;
import com.quotax.web.ApiException;
import org.springframework.stereotype.Service;

@Service
public class BillingService {
    public record Usage(String appId, String routeCode, Instant calledAt, CallService.Call call) {}
    public record AppTotal(String appId, long count, long inputTokens, long outputTokens, String chargedPoints) {}
    public record Bill(LocalDate bookDay, String status, String chargedPoints, List<AppTotal> applications) {}
    public record BillLine(String appId, String requestId, String callLedgerId, String providerReceiptId,
                           Instant calledAt, String chargedPoints) {}

    public List<Usage> usage(String appId, LocalDate date, CallService.Status status) {
        throw ApiException.pending();
    }

    public List<Bill> statements() {
        throw ApiException.pending();
    }

    public Bill preview() {
        throw ApiException.pending();
    }

    public List<BillLine> lines(LocalDate bookDay) {
        throw ApiException.pending();
    }
}
