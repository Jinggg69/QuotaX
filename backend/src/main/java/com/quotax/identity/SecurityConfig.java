package com.quotax.identity;

import java.io.IOException;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quotax.web.ApiError;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
class SecurityConfig {
    @Bean
    PasswordEncoder passwordEncoder() {
        return Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    }

    @Bean
    InMemoryUserDetailsManager operator(
            @Value("${quotax.operator.username}") String username,
            @Value("${quotax.operator.password}") String password,
            PasswordEncoder encoder) {
        if (username.isBlank() || password.isBlank()) {
            throw new IllegalArgumentException("Configure a non-empty QuotaX operator username and password");
        }
        return new InMemoryUserDetailsManager(
                User.withUsername(username).password(encoder.encode(password)).roles("OPERATOR").build());
    }

    @Bean
    @Order(1)
    SecurityFilterChain calls(HttpSecurity http, IdentityService identity, ObjectMapper json) throws Exception {
        return http.securityMatcher("/v1/**")
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(c -> c.disable())
                .csrf(c -> c.disable())
                .exceptionHandling(e -> e.authenticationEntryPoint((req, res, error) ->
                        unauthenticated(json, res, "需要有效的 API Key")))
                .addFilterBefore(new ApplicationKeyFilter(identity), UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(a -> a.anyRequest().hasRole("APPLICATION"))
                .build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain admin(HttpSecurity http, ObjectMapper json) throws Exception {
        return http.requestCache(c -> c.disable())
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, res, error) -> unauthenticated(json, res, "请先登录管理台"))
                        .accessDeniedHandler((req, res, error) -> write(json, res, 403, "FORBIDDEN", "操作未授权或 CSRF 校验失败")))
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/actuator/health", "/admin/v1/session/csrf",
                                "/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**").permitAll()
                        .requestMatchers("/admin/v1/**").hasRole("OPERATOR")
                        .anyRequest().denyAll())
                .formLogin(f -> f.loginProcessingUrl("/admin/v1/session/login").permitAll()
                        .successHandler((req, res, auth) -> res.setStatus(204))
                        .failureHandler((req, res, error) -> unauthenticated(json, res, "用户名或密码错误")))
                .logout(l -> l.logoutUrl("/admin/v1/session/logout")
                        .logoutSuccessHandler((req, res, auth) -> res.setStatus(204)))
                .build();
    }

    private static void unauthenticated(ObjectMapper json, HttpServletResponse response, String message) throws IOException {
        write(json, response, 401, "UNAUTHENTICATED", message);
    }

    private static void write(ObjectMapper json, HttpServletResponse response, int status,
                              String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        json.writeValue(response.getOutputStream(), new ApiError(code, message));
    }

    private static class ApplicationKeyFilter extends OncePerRequestFilter {
        private final IdentityService identity;

        ApplicationKeyFilter(IdentityService identity) {
            this.identity = identity;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            String header = request.getHeader("Authorization");
            if (header != null && header.regionMatches(true, 0, "Bearer ", 0, 7)) {
                String appId = identity.activeApplication(header.substring(7));
                if (appId != null) {
                    var authentication = UsernamePasswordAuthenticationToken.authenticated(
                            new CallingApplication(appId), null, AuthorityUtils.createAuthorityList("ROLE_APPLICATION"));
                    SecurityContextHolder.getContext().setAuthentication(authentication);
                }
            }
            chain.doFilter(request, response);
        }
    }
}
