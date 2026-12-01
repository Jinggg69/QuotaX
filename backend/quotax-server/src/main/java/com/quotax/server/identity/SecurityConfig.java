package com.quotax.server.identity;

import java.io.IOException;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quotax.common.ApiErrorCodes;
import com.quotax.common.ApiPaths;
import com.quotax.common.SecurityConstants;
import com.quotax.pojo.dto.CallingApplicationDTO;
import com.quotax.pojo.vo.ApiErrorVO;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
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
    // 提供用于散列运营密码的密码编码器。
    @Bean
    PasswordEncoder passwordEncoder() {
        return Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    }

    // 根据配置创建内存中的运营账号。
    @Bean
    InMemoryUserDetailsManager operator(
            @Value("${quotax.operator.username}") String username,
            @Value("${quotax.operator.password}") String password,
            PasswordEncoder encoder) {
        if (username.isBlank() || password.isBlank()) {
            throw new IllegalArgumentException("Configure a non-empty QuotaX operator username and password");
        }
        return new InMemoryUserDetailsManager(
                User.withUsername(username).password(encoder.encode(password)).roles(SecurityConstants.OPERATOR_ROLE).build());
    }

    // 为调用接口配置基于 API Key 的无状态鉴权。
    @Bean
    @Order(1)
    SecurityFilterChain calls(HttpSecurity http, IdentityService identity, ObjectMapper json) throws Exception {
        return http.securityMatcher(ApiPaths.APPLICATION_V1 + "/**")
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(c -> c.disable())
                .csrf(c -> c.disable())
                .exceptionHandling(e -> e.authenticationEntryPoint((req, res, error) ->
                        unauthenticated(json, res, "需要有效的 API Key")))
                .addFilterBefore(new ApplicationKeyFilter(identity), UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(a -> a.anyRequest().hasRole(SecurityConstants.APPLICATION_ROLE))
                .build();
    }

    // 为运营管理接口配置会话登录、权限检查和退出。
    @Bean
    @Order(2)
    SecurityFilterChain admin(HttpSecurity http, ObjectMapper json) throws Exception {
        return http.requestCache(c -> c.disable())
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, res, error) -> unauthenticated(json, res, "请先登录管理台"))
                        .accessDeniedHandler((req, res, error) ->
                                write(json, res, 403, ApiErrorCodes.FORBIDDEN, "操作未授权或 CSRF 校验失败")))
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/actuator/health", ApiPaths.ADMIN_SESSION + "/csrf",
                                "/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**").permitAll()
                        .requestMatchers(ApiPaths.ADMIN_V1 + "/**").hasRole(SecurityConstants.OPERATOR_ROLE)
                        .anyRequest().denyAll())
                .formLogin(f -> f.loginProcessingUrl(ApiPaths.ADMIN_SESSION + "/login").permitAll()
                        .successHandler((req, res, auth) -> res.setStatus(204))
                        .failureHandler((req, res, error) -> unauthenticated(json, res, "用户名或密码错误")))
                .logout(l -> l.logoutUrl(ApiPaths.ADMIN_SESSION + "/logout")
                        .logoutSuccessHandler((req, res, auth) -> res.setStatus(204)))
                .build();
    }

    // 为身份验证失败的请求写入统一的 401 响应。
    private static void unauthenticated(ObjectMapper json, HttpServletResponse response, String message) throws IOException {
        write(json, response, 401, ApiErrorCodes.UNAUTHENTICATED, message);
    }

    // 将指定状态和错误信息写入 JSON 响应。
    private static void write(ObjectMapper json, HttpServletResponse response, int status,
                              String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        json.writeValue(response.getOutputStream(), new ApiErrorVO(code, message));
    }

    private static class ApplicationKeyFilter extends OncePerRequestFilter {
        private final IdentityService identity;

        // 注入将有效 API Key 解析为应用身份的服务。
        ApplicationKeyFilter(IdentityService identity) {
            this.identity = identity;
        }

        // 解析 Bearer Key，识别出有效应用时写入安全上下文。
        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            String header = request.getHeader(HttpHeaders.AUTHORIZATION);
            String prefix = SecurityConstants.BEARER_PREFIX;
            if (header != null && header.regionMatches(true, 0, prefix, 0, prefix.length())) {
                String appId = identity.activeApplication(header.substring(prefix.length()));
                if (appId != null) {
                    var authentication = UsernamePasswordAuthenticationToken.authenticated(
                            new CallingApplicationDTO(appId), null,
                            AuthorityUtils.createAuthorityList(SecurityConstants.APPLICATION_AUTHORITY));
                    SecurityContextHolder.getContext().setAuthentication(authentication);
                }
            }
            chain.doFilter(request, response);
        }
    }
}
