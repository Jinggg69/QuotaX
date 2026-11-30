package com.quotax.quota;

import java.security.Principal;
import java.time.LocalDate;
import java.util.List;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/admin/v1")
@SecurityRequirement(name = "operatorSession")
class QuotaController {
    private final QuotaService service;

    QuotaController(QuotaService service) {
        this.service = service;
    }

    @GetMapping("/quota")
    QuotaService.Balance balance() {
        return service.balance();
    }

    @PostMapping("/grants")
    QuotaService.GrantResult grant(Principal operator, @Valid @RequestBody QuotaService.Grant grant) {
        return service.grant(operator.getName(), grant);
    }

    @GetMapping("/ledger")
    List<QuotaService.LedgerEntry> ledger(@RequestParam(required = false) String appId,
                                         @RequestParam(required = false) LocalDate date) {
        return service.ledger(appId, date);
    }
}
