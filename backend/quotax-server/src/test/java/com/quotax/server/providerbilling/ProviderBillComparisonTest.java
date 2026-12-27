package com.quotax.server.providerbilling;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.quotax.common.ProviderBillConstants.Difference;
import com.quotax.common.ProviderBillConstants.Status;
import com.quotax.pojo.entity.ProviderBillEntity;
import com.quotax.pojo.entity.ProviderBillLineEntity;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ProviderBillComparisonTest {
    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private static final BigDecimal ONE = BigDecimal.ONE;
    private static final ProviderBillEntity BILL = new ProviderBillEntity(
            LocalDate.of(2025, 12, 1), 1, "IMPORT", "operator", Instant.EPOCH);

    // 十进制金额按数值核对，零元与缺失的本地金额分别处理。
    @Test
    void zeroAndIncomplete() {
        var free = new ProviderBillLineEntity(BILL.billDay(), "free", ZERO, ONE, ONE, 1, 0, 0,
                new BigDecimal("0.000000000000"), ONE, ONE, null, null, null);
        var missing = new ProviderBillLineEntity(BILL.billDay(), "missing", ZERO, ONE, ONE, 1, 0, 1,
                null, ONE, ONE, null, null, null);
        var result = ProviderBillComparison.report(BILL, List.of(free, missing));
        assertThat(result.openCount()).isOne();
        assertThat(result.billedCny()).isEqualTo("0");
        assertThat(result.confirmedCny()).isNull();
        assertThat(result.lines().getFirst().status()).isEqualTo(Status.MATCHED);
        assertThat(result.lines().getFirst().confirmedCny()).isEqualTo("0");
        assertThat(result.lines().getLast().differences()).containsExactly(Difference.INCOMPLETE);
        assertThat(result.lines().getLast().deltaCny()).isNull();
    }

    // 复核后保留金额和用量两类差异，以供应商金额确认，差额可为负。
    @Test
    void reviewRetainsBothDifferences() {
        var row = new ProviderBillLineEntity(BILL.billDay(), "model", ONE, ONE, ONE, 1, 0, 0,
                new BigDecimal("1.000000000001"), ONE, ZERO, "operator", "账单已核实", Instant.EPOCH);
        var result = ProviderBillComparison.report(BILL, List.of(row));
        var line = result.lines().getFirst();
        assertThat(line.differences()).containsExactly(Difference.USAGE_MISMATCH, Difference.AMOUNT_MISMATCH);
        assertThat(line.deltaCny()).isEqualTo("-0.000000000001");
        assertThat(line.status()).isEqualTo(Status.REVIEWED);
        assertThat(result.confirmedCny()).isEqualTo("1");
    }

    // 仅有本地记录时，人工结案也不能推断供应商费用。
    @Test
    void absentBillHasNoConfirmedAmount() {
        var row = new ProviderBillLineEntity(BILL.billDay(), "model", null, null, null, 1, 0, 0,
                ONE, ONE, ONE, "operator", "已查明账期差异", Instant.EPOCH);
        var result = ProviderBillComparison.report(BILL, List.of(row));
        assertThat(result.lines().getFirst().differences()).containsExactly(Difference.MISSING_PROVIDER);
        assertThat(result.lines().getFirst().confirmedCny()).isNull();
        assertThat(result.confirmedCny()).isNull();
        assertThat(result.billedCny()).isNull();
    }
}
