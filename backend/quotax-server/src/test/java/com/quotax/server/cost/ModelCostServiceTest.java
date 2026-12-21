package com.quotax.server.cost;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;

import com.quotax.common.DeepSeekConstants;
import com.quotax.common.QuotaConstants;
import com.quotax.pojo.dto.EstimatedUsageDTO;
import com.quotax.pojo.dto.ProviderResultDTO;
import com.quotax.pojo.dto.ProviderTraceDTO;
import com.quotax.pojo.dto.ReceiptDTO;
import com.quotax.pojo.entity.GatewayCallEntity;
import com.quotax.pojo.entity.ModelCostEntity;
import com.quotax.pojo.entity.ModelPriceEntity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class ModelCostServiceTest {
    private static final String MODEL = DeepSeekConstants.DEFAULT_MODEL;
    private final ModelCostMapper mapper = mock(ModelCostMapper.class);
    private final ModelCostService costs = new ModelCostService(mapper, Clock.system(QuotaConstants.BOOKING_ZONE));
    private final GatewayCallEntity call = mock(GatewayCallEntity.class);

    // 构造跨上海午夜的计量样例并捕获实际写入的快照。
    private ModelCostEntity capture(Long hit, Long miss, String generated) {
        when(call.providerType()).thenReturn("deepseek");
        when(call.modelName()).thenReturn(MODEL);
        when(call.createdAt()).thenReturn(Instant.parse("2026-12-21T15:59:59Z"));
        var trace = new ProviderTraceDTO("response", MODEL, "stop", 100, hit, miss,
                generated == null ? null : Instant.parse(generated));
        var receipt = new ReceiptDTO("provider", ReceiptDTO.Outcome.SUCCESS, 129L, 81L);
        costs.record(call, new ProviderResultDTO(receipt, null, null, trace));
        var saved = ArgumentCaptor.forClass(ModelCostEntity.class);
        verify(mapper).save(saved.capture());
        return saved.getValue();
    }

    // 验证混合、全命中、未命中以及无生成时间时按发起时间计价。
    @ParameterizedTest
    @CsvSource({"0,129,0.000453", "64,65,0.00039028", "129,0,0.00032658"})
    void preciseCost(long hit, long miss, String amount) {
        var day = LocalDate.of(2026, 12, 21);
        when(mapper.activePrice(MODEL, day)).thenReturn(new ModelPriceEntity(MODEL, day, new BigDecimal("0.02"),
                BigDecimal.ONE, BigDecimal.valueOf(4), null, null, null, "测试价"));
        assertThat(capture(hit, miss, null).amount()).isEqualByComparingTo(amount);
    }

    // 跨午夜按生成时间选择新价格，高峰价独立于空闲价。
    @Test
    void selectsNewVersion() {
        var day = LocalDate.of(2026, 12, 22);
        when(mapper.activePrice(MODEL, day)).thenReturn(new ModelPriceEntity(MODEL, day, null, null, null,
                new BigDecimal("0.04"), BigDecimal.TWO, BigDecimal.valueOf(8), "新价格"));
        var snapshot = capture(0L, 129L, "2026-12-22T01:00:00Z");
        assertThat(snapshot.priceVersion()).isEqualTo(day);
        assertThat(snapshot.amount()).isEqualByComparingTo("0.000906");
    }

    // 计量矛盾或缺失时不能生成金额。
    @ParameterizedTest
    @CsvSource({",129", "0,", "65,65", "-1,130", "9223372036854775807,130"})
    void incomplete(Long hit, Long miss) {
        assertThat(capture(hit, miss, null).amount()).isNull();
        verify(mapper, never()).activePrice(any(), any());
    }

    // 价格查询异常时仍然保留缓存计量证据。
    @Test
    void preservesTraceOnFailure() {
        when(mapper.activePrice(any(), any())).thenThrow(new IllegalStateException());
        var snapshot = capture(64L, 65L, null);
        assertThat(snapshot.amount()).isNull();
        assertThat(snapshot.cacheHit()).isEqualTo(64L);
    }

    // 按试算时段及全未命中假设计算参考费用，价格不可用时返回空值。
    @Test
    void previewUsesCurrentRatesWithoutSaving() {
        var day = LocalDate.of(2026, 12, 21);
        var usage = new EstimatedUsageDTO(707, 200);
        var off = new ModelCostService(mapper, Clock.fixed(Instant.parse("2026-12-21T00:59:59Z"), QuotaConstants.BOOKING_ZONE));
        var peak = new ModelCostService(mapper, Clock.fixed(Instant.parse("2026-12-21T01:00:00Z"), QuotaConstants.BOOKING_ZONE));
        assertThat(off.previewCny(MODEL, usage)).isNull();
        when(mapper.activePrice(MODEL, day)).thenReturn(new ModelPriceEntity(MODEL, day,
                new BigDecimal("0.02"), BigDecimal.ONE, BigDecimal.valueOf(4),
                new BigDecimal("0.04"), BigDecimal.TWO, BigDecimal.valueOf(8), "测试价"));
        assertThat(off.previewCny(MODEL, usage)).isEqualTo("0.001507");
        assertThat(peak.previewCny(MODEL, usage)).isEqualTo("0.003014");
        when(mapper.activePrice(MODEL, day)).thenThrow(new IllegalStateException());
        assertThat(peak.previewCny(MODEL, usage)).isNull();
        verify(mapper, never()).save(any());
    }

    // 验证工作日的高峰边界、节假日、周末和日历未覆盖的年份。
    @ParameterizedTest
    @CsvSource({"2026-12-21T08:59,OFF_PEAK", "2026-12-21T09:00,PEAK", "2026-12-21T12:00,OFF_PEAK",
            "2026-12-21T14:00,PEAK", "2026-12-21T18:00,OFF_PEAK", "2027-02-08T10:00,OFF_PEAK",
            "2027-01-31T10:00,OFF_PEAK", "2028-03-01T10:00,"})
    void period(String localTime, String expected) {
        assertThat(ModelCostService.period(ZonedDateTime.parse(localTime + "+08:00[Asia/Shanghai]"))).isEqualTo(expected);
    }
}
