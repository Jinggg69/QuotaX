package com.quotax.server.providerbilling;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import com.quotax.common.GatewayConstants;
import com.quotax.common.ProviderBillConstants;
import com.quotax.common.ProviderBillConstants.Difference;
import com.quotax.common.ProviderBillConstants.Status;
import com.quotax.pojo.entity.ProviderBillEntity;
import com.quotax.pojo.entity.ProviderBillLineEntity;
import com.quotax.pojo.vo.ProviderBillLineVO;
import com.quotax.pojo.vo.ProviderBillVO;

final class ProviderBillComparison {
    // 禁止实例化核对规则类。
    private ProviderBillComparison() {}

    // 只有全部模型存在供应商金额且均已确认，才给出整日确认金额。
    static ProviderBillVO report(ProviderBillEntity bill, List<ProviderBillLineEntity> rows) {
        var lines = rows.stream().map(ProviderBillComparison::compare).toList();
        int open = (int) lines.stream().filter(line -> line.status() == Status.OPEN).count();
        var amounts = rows.stream().map(ProviderBillLineEntity::billedCny).filter(java.util.Objects::nonNull).toList();
        String total = amounts.isEmpty() ? null : decimal(amounts.stream().reduce(BigDecimal.ZERO, BigDecimal::add));
        return new ProviderBillVO(GatewayConstants.DEEPSEEK_PROVIDER, ProviderBillConstants.CURRENCY,
                bill.billDay(), bill.version(), bill.operation(), bill.operatorName(), bill.createdAt(), open,
                total, open == 0 && amounts.size() == rows.size() ? total : null, lines);
    }

    // 数据不完整时保留证据缺口，仅在两侧均可比较时计算差额。
    static ProviderBillLineVO compare(ProviderBillLineEntity row) {
        List<Difference> differences = new ArrayList<>();
        if (row.billedCny() == null) {
            differences.add(Difference.MISSING_PROVIDER);
        }
        if (row.settled() == 0 && row.pending() == 0) {
            differences.add(Difference.MISSING_LOCAL);
        }
        if (row.pending() > 0) {
            differences.add(Difference.PENDING);
        }
        if (row.incomplete() > 0) {
            differences.add(Difference.INCOMPLETE);
        }
        BigDecimal delta = null;
        if (row.billedCny() != null && row.pending() == 0 && row.settled() > 0) {
            if (row.localInput() != null && row.localOutput() != null
                    && (row.localInput().compareTo(row.billedInput()) != 0
                    || row.localOutput().compareTo(row.billedOutput()) != 0)) {
                differences.add(Difference.USAGE_MISMATCH);
            }
            if (row.estimatedCny() != null) {
                delta = row.billedCny().subtract(row.estimatedCny());
                if (delta.signum() != 0) {
                    differences.add(Difference.AMOUNT_MISMATCH);
                }
            }
        }
        Status status = differences.isEmpty() ? Status.MATCHED
                : row.reviewedBy() == null ? Status.OPEN : Status.REVIEWED;
        return new ProviderBillLineVO(row.modelName(), status, List.copyOf(differences),
                decimal(row.billedCny()), decimal(row.billedInput()), decimal(row.billedOutput()),
                row.settled(), row.pending(), row.incomplete(), decimal(row.estimatedCny()),
                decimal(row.localInput()), decimal(row.localOutput()), decimal(delta),
                status == Status.OPEN ? null : decimal(row.billedCny()),
                row.reviewedBy(), row.reason(), row.reviewedAt());
    }

    // 以普通十进制字符串传输金额及用量，保留未知值。
    static String decimal(BigDecimal value) {
        return value == null ? null : value.stripTrailingZeros().toPlainString();
    }
}
