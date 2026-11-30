package com.quotax.gateway;

import com.quotax.web.ApiException;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/admin/v1/demo/calls")
@SecurityRequirement(name = "operatorSession")
class DemoController {
    enum Scenario { SUCCESS, FREE_FAILURE, TIMEOUT_RECOVERY, OVER_CAP }
    record DemoCall(@NotBlank String appId, @NotBlank String requestKey, @NotBlank String routeCode,
                    @NotNull Scenario scenario, @NotNull CallService.Parameters parameters) {}

    @PostMapping
    CallService.Call submit(@Valid @RequestBody DemoCall call) {
        // TODO: Enable only in demo mode and resolve the selected application before dispatch.
        throw ApiException.pending();
    }
}
