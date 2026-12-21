package com.quotax.server.gateway;

import com.quotax.common.ApiErrorCodes;
import com.quotax.pojo.dto.EstimatedUsageDTO;
import com.quotax.pojo.dto.ParametersDTO;
import com.quotax.pojo.vo.BalanceVO;
import com.quotax.server.cost.ModelCostService;
import com.quotax.server.pricing.DefaultPricingPolicy;
import com.quotax.server.provider.ProviderGateway;
import com.quotax.server.quota.QuotaService;
import com.quotax.server.ratelimit.CallRateLimiter;
import com.quotax.server.web.ApiException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class CallEstimateTest {
    private final CallMapper mapper = mock(CallMapper.class);
    private final QuotaService quota = mock(QuotaService.class);
    private final ProviderGateway provider = mock(ProviderGateway.class);
    private final CallRateLimiter limiter = mock(CallRateLimiter.class);
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);
    private final ModelCostService costs = mock(ModelCostService.class);
    private final CallService calls = new CallService(mapper, new DefaultPricingPolicy(), quota, provider,
            transactions, null, null, limiter, costs, 30);

    // 所有试算均禁止发起计费调用、锁定账户、写入网关或消耗令牌。
    @AfterEach
    void verifyReadOnly() {
        verifyNoInteractions(mapper, limiter, transactions);
        verify(quota, never()).lockSharedAccount();
        verify(provider, never()).invokeWithResult(any(), any(), any(), any());
        verify(costs, never()).record(any(), any());
    }

    // 输入估算包含提示词，按缺口向上取整需要减少的输出量，调整后重新计算。
    @Test
    void suggestsAffordableLimit() {
        when(quota.balance()).thenReturn(new BalanceVO("1000", "123", "8"));
        when(provider.providerType()).thenReturn("deepseek");
        when(provider.modelName()).thenReturn("deepseek-flash");
        when(provider.estimateUsage(any())).thenReturn(new EstimatedUsageDTO(707, 200),
                new EstimatedUsageDTO(707, 146), new EstimatedUsageDTO(707, 100));
        when(costs.previewCny("deepseek-flash", new EstimatedUsageDTO(707, 200))).thenReturn("0.001507");
        var estimate = calls.estimate("summary", new ParametersDTO("正文", 200));
        assertThat(estimate.estimatedInputTokens()).isEqualTo(707);
        assertThat(estimate.availablePoints()).isEqualTo("1000");
        assertThat(estimate.reservedPoints()).isEqualTo("1107");
        assertThat(estimate.shortfallPoints()).isEqualTo("107");
        assertThat(estimate.affordableMaxOutputTokens()).isEqualTo(146);
        assertThat(estimate.estimatedCny()).isEqualTo("0.001507");
        assertThat(calls.estimate("summary", new ParametersDTO("正文", 146)).reservedPoints()).isEqualTo("999");
        var adjusted = calls.estimate("summary", new ParametersDTO("正文", 100));
        assertThat(adjusted.reservedPoints()).isEqualTo("907");
        assertThat(adjusted.shortfallPoints()).isEqualTo("0");
        assertThat(adjusted.affordableMaxOutputTokens()).isNull();
    }

    // 余额恰好够用、低于最低输入成本及长整型余额均按整数精确处理。
    @Test
    void handlesBoundaries() {
        when(quota.balance()).thenReturn(new BalanceVO("30", "10", "1"), new BalanceVO("11", "0", "2"),
                new BalanceVO(Long.toString(Long.MAX_VALUE), "0", "3"));
        when(provider.estimateUsage(any())).thenReturn(new EstimatedUsageDTO(10, 10));
        var input = new ParametersDTO("0123456789", 10);
        assertThat(calls.estimate("summary", input).shortfallPoints()).isEqualTo("0");
        var poor = calls.estimate("summary", input);
        assertThat(poor.shortfallPoints()).isEqualTo("19");
        assertThat(poor.affordableMaxOutputTokens()).isNull();
        assertThat(calls.estimate("summary", input).availablePoints()).isEqualTo(Long.toString(Long.MAX_VALUE));
        verifyNoInteractions(costs);
    }

    // 分类使用固定单价，模型输出上限不参与点数扣减。
    @Test
    void classificationIsFixed() {
        when(quota.balance()).thenReturn(new BalanceVO("4", "100", "1"));
        when(provider.estimateUsage(any())).thenReturn(new EstimatedUsageDTO(700, 32));
        var estimate = calls.estimate("classify", new ParametersDTO("分类正文", null));
        assertThat(estimate.reservedPoints()).isEqualTo("5");
        assertThat(estimate.shortfallPoints()).isEqualTo("1");
        assertThat(estimate.affordableMaxOutputTokens()).isNull();
    }

    // 复用正式路由校验，非法试算在读取余额和访问模型适配器前被拒绝。
    @Test
    void invalidRequests() {
        assertThatThrownBy(() -> calls.estimate("summary", new ParametersDTO("  ", 200)))
                .isInstanceOf(ApiException.class).hasMessageContaining("空白");
        assertThatThrownBy(() -> calls.estimate("classify", new ParametersDTO("发票", 1)))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> calls.estimate("summary", new ParametersDTO("发票", 2001)))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> calls.estimate("other", new ParametersDTO("发票", 100)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ApiErrorCodes.ROUTE_NOT_FOUND));
        verifyNoInteractions(quota, provider, costs);
    }
}
