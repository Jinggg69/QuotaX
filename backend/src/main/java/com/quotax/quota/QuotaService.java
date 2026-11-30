package com.quotax.quota;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.quotax.web.ApiException;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.stereotype.Service;

@Service
public class QuotaService {
    public record Balance(String available, String held, String version) {}
    public record Grant(@NotBlank @Size(max = 128) String operationId,
                        @NotBlank @Pattern(regexp = "[1-9][0-9]{0,18}") String points,
                        @NotBlank @Size(max = 255) String reason) {}
    public record GrantResult(String operationId, String ledgerId, Balance balance) {}
    public record LedgerEntry(String id, String reference, String action, Balance before,
                              Balance after, String chargedPoints, Instant bookedAt, LocalDate bookDay) {}

    public Balance balance() {
        throw ApiException.pending();
    }

    public GrantResult grant(String operator, Grant grant) {
        // TODO: Apply once per operationId and record the operator and the balance change.
        throw ApiException.pending();
    }

    public List<LedgerEntry> ledger(String appId, LocalDate date) {
        throw ApiException.pending();
    }
}
