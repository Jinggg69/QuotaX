package com.quotax.reconciliation;

import java.security.Principal;
import java.util.List;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/admin/v1/recon-diffs")
@SecurityRequirement(name = "operatorSession")
class ReconciliationController {
    private final ReconciliationService service;

    ReconciliationController(ReconciliationService service) {
        this.service = service;
    }

    @GetMapping
    List<ReconciliationService.Difference> differences() {
        return service.differences();
    }

    @PostMapping("/{id}/actions")
    ReconciliationService.Difference act(Principal operator, @PathVariable String id,
                                         @Valid @RequestBody ReconciliationService.Action action) {
        return service.act(operator.getName(), id, action);
    }
}
