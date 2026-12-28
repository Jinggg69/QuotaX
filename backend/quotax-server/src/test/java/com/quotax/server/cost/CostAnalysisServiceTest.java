package com.quotax.server.cost;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.quotax.pojo.entity.CostGroupEntity;
import com.quotax.pojo.entity.CostMetricsEntity;
import com.quotax.server.web.ApiException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class CostAnalysisServiceTest {
    private final LocalDate start = LocalDate.of(2026, 12, 21);
    private final CostAnalysisMapper mapper = mock(CostAnalysisMapper.class);
    private final CostAnalysisService service = new CostAnalysisService(mapper);

    // 校验区间上限和日期顺序，对空数据补齐连续日期并保留未知金额。
    @Test
    void validatesRangeAndFillsDays() {
        assertThatThrownBy(() -> service.analyze(start, start.minusDays(1), null, null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.analyze(start, start.plusDays(90), null, null)).isInstanceOf(ApiException.class);
        verifyNoInteractions(mapper);
        var report = service.analyze(start, start.plusDays(89), "", "");
        assertThat(report.trend()).hasSize(90);
        assertThat(report.trend().getLast().date()).isEqualTo(start.plusDays(89));
        assertThat(report.summary().total()).isZero();
        assertThat(report.summary().estimatedCny()).isNull();
        assertThat(report.summary().cacheHitPercent()).isNull();
        assertThat(report.applications()).isEmpty();
    }

    // 有记录且单价为零时保留零元，比例没有有效分母时返回空值。
    @Test
    void handlesZeroPrice() {
        var row = new CostMetricsEntity(null, 1, 1, 0, 0, BigDecimal.ZERO,
                new BigDecimal("9223372036854775808"), null, null, null, null);
        when(mapper.daily(any())).thenReturn(List.of(row));
        when(mapper.models(any())).thenReturn(List.of(new CostGroupEntity("model", "model", 1, BigDecimal.ZERO)));
        var report = service.analyze(start, start, null, null);
        assertThat(report.summary().estimatedCny()).isEqualTo("0");
        assertThat(report.summary().chargedPoints()).isEqualTo("9223372036854775808");
        assertThat(report.models().getFirst().sharePercent()).isNull();
    }
}
