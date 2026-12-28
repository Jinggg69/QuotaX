package com.quotax.server.budget;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import com.quotax.common.CostBudgetConstants.Level;
import com.quotax.pojo.entity.CostBudgetEntity;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CostBudgetServiceTest {
    private final CostBudgetEntity budget = new CostBudgetEntity(1, LocalDate.of(2026, 1, 1),
            new BigDecimal("0.00001"), 80, true, "ops", Instant.EPOCH, null);

    // 临界点按原金额比较，显示精度不能提前触发预警。
    @Test
    void exactThresholds() {
        var below = CostBudgetService.usage(new BigDecimal("0.000007999999"), budget);
        assertThat(below.usedPercent()).isEqualTo("79.99");
        assertThat(below.level()).isNull();
        assertThat(CostBudgetService.usage(new BigDecimal("0.000008"), budget).level()).isEqualTo(Level.WARNING);
        assertThat(CostBudgetService.usage(new BigDecimal("0.00001"), budget).level()).isEqualTo(Level.LIMIT);
        var over = CostBudgetService.usage(new BigDecimal("0.000010000001"), budget);
        assertThat(over.remainingCny()).isEqualTo("-0.000000000001");
        assertThat(over.level()).isEqualTo(Level.LIMIT);
    }

    // 无计量依据不标为零费用，真实零费用仍有完整的余额。
    @Test
    void unknownAndZero() {
        assertThat(CostBudgetService.usage(null, budget).usedPercent()).isNull();
        assertThat(CostBudgetService.usage(BigDecimal.ZERO, budget).remainingCny()).isEqualTo("0.00001");
    }
}
