package com.quotax.gateway;

import com.quotax.identity.CallingApplication;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/v1/calls")
@SecurityRequirement(name = "apiKey")
class CallController {
    private final CallService service;

    CallController(CallService service) {
        this.service = service;
    }

    @PostMapping("/{routeCode}")
    ResponseEntity<CallService.Call> call(@AuthenticationPrincipal CallingApplication app,
            @PathVariable String routeCode,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key,
            @RequestBody CallService.Parameters parameters) {
        var call = service.submit(app, routeCode, key, parameters);
        if (call.status() == CallService.Status.RELEASED) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(call);
        }
        if (call.status() == CallService.Status.SETTLED) {
            return ResponseEntity.ok(call);
        }
        return ResponseEntity.accepted().body(call);
    }

    @GetMapping("/{requestId}")
    CallService.Call find(@AuthenticationPrincipal CallingApplication app, @PathVariable String requestId) {
        return service.find(app, requestId);
    }
}
