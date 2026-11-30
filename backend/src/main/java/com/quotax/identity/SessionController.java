package com.quotax.identity;

import java.security.Principal;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/admin/v1/session")
class SessionController {
    record Operator(String username) {}
    record Csrf(String headerName, String token) {}

    @GetMapping
    Operator current(Principal principal) {
        return new Operator(principal.getName());
    }

    @GetMapping("/csrf")
    ResponseEntity<Csrf> csrf(CsrfToken token) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new Csrf(token.getHeaderName(), token.getToken()));
    }
}
