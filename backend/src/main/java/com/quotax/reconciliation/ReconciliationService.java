package com.quotax.reconciliation;

import java.util.List;

import com.quotax.web.ApiException;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.stereotype.Service;

@Service
public class ReconciliationService {
    public enum ActionType { RECHECK, APPROVE_CAP, REBUILD_DRAFT }
    public record Action(@NotNull ActionType type, @NotBlank @Size(max = 128) String operationId,
                         @NotBlank @Size(max = 255) String reason) {}
    public record Difference(String id, String rule, String status, String expected, String actual,
                             List<String> evidenceIds) {}

    public List<Difference> differences() {
        throw ApiException.pending();
    }

    public Difference act(String operator, String id, Action action) {
        throw ApiException.pending();
    }
}
