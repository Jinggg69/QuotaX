package com.quotax.server.gateway;

import com.quotax.common.ApiErrorCodes;
import com.quotax.pojo.dto.CallingApplicationDTO;
import com.quotax.pojo.dto.DemoCallDTO;
import com.quotax.pojo.dto.ParametersDTO;
import com.quotax.server.pricing.PricingPolicy;
import com.quotax.server.provider.MockProviderGateway;
import com.quotax.server.provider.ProviderGateway;
import com.quotax.server.quota.QuotaService;
import com.quotax.server.ratelimit.CallRateLimiter;
import com.quotax.server.web.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class ProviderDemoTest {
    // 验证只有显式支持演示的上游可进入预占流程，其余上游拒绝所有演示场景。
    @Test
    void onlyOptedInProvidersHandleDemoCalls() {
        assertThat(new MockProviderGateway().supportsDemoScenarios()).isTrue();
        var gateway = mock(ProviderGateway.class, CALLS_REAL_METHODS);
        var limiter = mock(CallRateLimiter.class);
        var pricing = mock(PricingPolicy.class);
        var mapper = mock(CallMapper.class);
        var quota = mock(QuotaService.class);
        var service = new CallService(mapper, pricing, quota, gateway, null, null, null, limiter, null, 30);
        for (var scenario : DemoCallDTO.Scenario.values()) {
            assertThatThrownBy(() -> service.submit(new CallingApplicationDTO("app"), "summary",
                    "key", new ParametersDTO("测试", 10), scenario))
                    .isInstanceOfSatisfying(ApiException.class, error -> {
                        assertThat(error.status()).isEqualTo(HttpStatus.FORBIDDEN);
                        assertThat(error.code()).isEqualTo(ApiErrorCodes.DEMO_MODE_DISABLED);
                    });
        }
        verify(gateway, times(DemoCallDTO.Scenario.values().length)).supportsDemoScenarios();
        verifyNoMoreInteractions(gateway);
        verifyNoInteractions(mapper, pricing, quota, limiter);
    }
}
