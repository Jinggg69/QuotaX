package com.quotax.server.pricing;

import com.quotax.pojo.dto.ParametersDTO;
import com.quotax.pojo.dto.ReceiptDTO;
import com.quotax.pojo.dto.SnapshotDTO;
import com.quotax.server.web.ApiException;
import org.junit.jupiter.api.Test;

import static com.quotax.common.GatewayConstants.ROUTE_CLASSIFY;
import static com.quotax.common.GatewayConstants.ROUTE_SUMMARY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DefaultPricingPolicyTest {
    private final DefaultPricingPolicy pricing = new DefaultPricingPolicy();

    // 验证摘要预占按字符上界计算，调价后仍按旧快照和实际用量扣费。
    @Test
    void settlesWithOriginalSnapshot() {
        var request = pricing.validateAndNormalize(ROUTE_SUMMARY, new ParametersDTO(" 012345678🚀 ", 10));
        var snapshot = pricing.current(ROUTE_SUMMARY);
        assertThat(pricing.reserve(snapshot, request.inputUpperBound(), request.outputLimit())).isEqualTo(30);
        pricing.updateSnapshot(ROUTE_SUMMARY, new SnapshotDTO("v2", SnapshotDTO.Mode.TOKEN, 0, 2, 4));
        var receipt = new ReceiptDTO("summary", ReceiptDTO.Outcome.SUCCESS, 8L, 5L);
        assertThat(pricing.calculateCharge(snapshot, receipt)).isEqualTo(18);
        assertThat(pricing.calculateCharge(pricing.current(ROUTE_SUMMARY), receipt)).isEqualTo(36);
    }

    // 验证按次计费不要求 Token 用量，也不接受输出上限。
    @Test
    void chargesFlatRateForClassification() {
        var snapshot = pricing.current(ROUTE_CLASSIFY);
        assertThat(pricing.reserve(snapshot, 0, 0)).isEqualTo(5);
        var receipt = new ReceiptDTO("classify", ReceiptDTO.Outcome.SUCCESS, null, null);
        assertThat(pricing.calculateCharge(snapshot, receipt)).isEqualTo(5);
        assertThatThrownBy(() -> pricing.validateAndNormalize(ROUTE_CLASSIFY, new ParametersDTO("工单", 1)))
                .isInstanceOf(ApiException.class);
    }

    // 拒绝负数、缺失或溢出的摘要用量，避免异常回执产生错误扣费。
    @Test
    void rejectsInvalidMetering() {
        var snapshot = pricing.current(ROUTE_SUMMARY);
        for (Long tokens : new Long[]{-1L, null}) {
            var receipt = new ReceiptDTO("summary", ReceiptDTO.Outcome.SUCCESS, tokens, 1L);
            assertThatThrownBy(() -> pricing.calculateCharge(snapshot, receipt))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        var overflow = new ReceiptDTO("summary", ReceiptDTO.Outcome.SUCCESS, 1L, Long.MAX_VALUE);
        assertThatThrownBy(() -> pricing.calculateCharge(snapshot, overflow)).isInstanceOf(ArithmeticException.class);
    }
}
