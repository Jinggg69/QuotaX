package com.quotax.identity;

import java.util.List;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/admin/v1/apps")
@SecurityRequirement(name = "operatorSession")
class AppAdminController {
    record NewApp(@NotBlank @Size(max = 100) String name) {}

    private final IdentityService service;

    AppAdminController(IdentityService service) {
        this.service = service;
    }

    @GetMapping
    List<IdentityMapper.App> apps() {
        return service.apps();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    IdentityMapper.App create(@Valid @RequestBody NewApp input) {
        return service.createApp(input.name());
    }

    @GetMapping("/{appId}/keys")
    List<IdentityMapper.Key> keys(@PathVariable String appId) {
        return service.keys(appId);
    }

    @PostMapping("/{appId}/keys")
    ResponseEntity<IdentityService.IssuedKey> issue(@PathVariable String appId) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(service.issueKey(appId));
    }

    @DeleteMapping("/{appId}/keys/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revoke(@PathVariable String appId, @PathVariable String id) {
        service.revokeKey(appId, id);
    }
}
