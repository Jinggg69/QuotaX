package com.quotax.server.gateway;

import java.time.Clock;
import java.util.List;

import com.quotax.common.ApiErrorCodes;
import com.quotax.common.GatewayConstants;
import com.quotax.pojo.dto.CallingApplicationDTO;
import com.quotax.pojo.dto.ParametersDTO;
import com.quotax.pojo.entity.GatewayCallEntity;
import com.quotax.server.cost.ModelCostService;
import com.quotax.server.pricing.DefaultPricingPolicy;
import com.quotax.server.provider.ProviderGateway;
import com.quotax.server.quota.QuotaService;
import com.quotax.server.ratelimit.CallRateLimiter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(CallController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({CallService.class, DefaultPricingPolicy.class})
class CallRateLimitWebTest {
    @Autowired MockMvc mvc;
    @Autowired DefaultPricingPolicy pricing;
    @MockitoBean CallMapper mapper;
    @MockitoBean CallRateLimiter limiter;
    @MockitoBean ModelCostService costs;
    @MockitoBean QuotaService quota;
    @MockitoBean ProviderGateway provider;
    @MockitoBean TransactionTemplate transactions;
    @MockitoBean Clock clock;

    // 在鉴权之后的入口模拟已认证应用。
    @BeforeEach
    void authenticate() {
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new CallingApplicationDTO("app"), null, List.of()));
    }

    // 清理认证上下文并确保限流或重放路径未进入账务事务和派发阶段。
    @AfterEach
    void verifyNoReservation() {
        SecurityContextHolder.clearContext();
        verifyNoInteractions(transactions, quota, provider);
    }

    // 验证限流状态码、统一错误体及整秒重试头。
    @Test
    void rejectsBeforeReservation() throws Exception {
        when(limiter.retryAfterSeconds("app")).thenReturn(3L);
        submit("text").andExpect(status().isTooManyRequests())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "3"))
                .andExpect(jsonPath("$.code").value(ApiErrorCodes.RATE_LIMIT_EXCEEDED));
    }

    // 已有记录优先于限流，错误请求、异参冲突与查询均不消耗令牌。
    @Test
    void validationReplayConflictAndQuerySkipLimiter() throws Exception {
        var call = settled();
        when(mapper.findByIdempotencyKey("app", "key")).thenReturn(call);
        when(mapper.findByAppAndRequestId("app", "id")).thenReturn(call);
        submit(" ").andExpect(status().isBadRequest());
        submit("text").andExpect(status().isOk()).andExpect(jsonPath("$.requestId").value("id"));
        submit("other").andExpect(status().isConflict()).andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER));
        mvc.perform(get("/v1/calls/id")).andExpect(status().isOk());
        verifyNoInteractions(limiter);
    }

    // 首查未命中但拒绝前并发提交成功时仍返回原调用。
    @Test
    void rechecksBeforeReturning429() throws Exception {
        var call = settled();
        when(mapper.findByIdempotencyKey("app", "key")).thenReturn(null, call);
        when(limiter.retryAfterSeconds("app")).thenReturn(2L);
        submit("text").andExpect(status().isOk()).andExpect(jsonPath("$.requestId").value("id"));
        verify(limiter).retryAfterSeconds("app");
    }

    // 构造已结算的按次调用及真实规范化指纹。
    private GatewayCallEntity settled() {
        var call = mock(GatewayCallEntity.class);
        when(call.requestId()).thenReturn("id");
        when(call.status()).thenReturn("SETTLED");
        when(call.requestFingerprint()).thenReturn(pricing.validateAndNormalize(
                GatewayConstants.ROUTE_CLASSIFY, new ParametersDTO("text", null)).fingerprint());
        return call;
    }

    // 使用相同幂等键提交分类请求。
    private ResultActions submit(String text) throws Exception {
        return mvc.perform(post("/v1/calls/classify")
                .header(GatewayConstants.IDEMPOTENCY_KEY_HEADER, "key")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"" + text + "\"}"));
    }
}
