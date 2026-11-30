package com.quotax.billing;

import java.time.LocalDate;
import java.util.List;

import com.quotax.gateway.CallService;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/admin/v1")
@SecurityRequirement(name = "operatorSession")
class BillingController {
    private final BillingService billing;

    BillingController(BillingService billing) {
        this.billing = billing;
    }

    @GetMapping("/usage")
    List<BillingService.Usage> usage(@RequestParam(required = false) String appId,
            @RequestParam(required = false) LocalDate date, @RequestParam(required = false) CallService.Status status) {
        return billing.usage(appId, date, status);
    }

    @GetMapping("/statements")
    List<BillingService.Bill> statements() {
        return billing.statements();
    }

    @GetMapping("/statements/preview")
    BillingService.Bill preview() {
        return billing.preview();
    }

    @GetMapping("/statements/{date}/lines")
    List<BillingService.BillLine> lines(@PathVariable LocalDate date) {
        return billing.lines(date);
    }
}
