package com.quotax.server.budget;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.quotax.common.ApiErrorCodes;
import com.quotax.common.QuotaConstants;
import com.quotax.pojo.entity.CostMetricsEntity;
import com.quotax.pojo.vo.BudgetExecutionDayVO;
import com.quotax.pojo.vo.BudgetExecutionVO;
import com.quotax.pojo.vo.BudgetPeriodVO;
import com.quotax.pojo.vo.BudgetUsageVO;
import com.quotax.pojo.vo.ProviderBillSummaryVO;
import com.quotax.server.cost.CostAnalysisService;
import com.quotax.server.identity.IdentityService;
import com.quotax.server.providerbilling.ProviderBillService;
import com.quotax.server.web.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import static com.quotax.common.CostBudgetConstants.REPORT_DAYS;
import static com.quotax.server.budget.CostBudgetService.*;

@Service
public class BudgetExecutionService {
    private final CostBudgetMapper budgets;
    private final CostAnalysisService costs;
    private final ProviderBillService bills;
    private final IdentityService identity;
    private final Clock clock;

    // 执行报表沿用日预算的调用日、计量快照和整日确认规则。
    BudgetExecutionService(CostBudgetMapper budgets, CostAnalysisService costs, ProviderBillService bills,
                           IdentityService identity, Clock clock) {
        this.budgets = budgets;
        this.costs = costs;
        this.bills = bills;
        this.identity = identity;
        this.clock = clock.withZone(QuotaConstants.BOOKING_ZONE);
    }

    // 在同一快照内批量读取整个区间，补全无调用日期，查看报表不触发任何预警。
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BudgetExecutionVO report(LocalDate start, LocalDate end, String appId) {
        if (start.getYear() < 1970 || start.isAfter(end) || end.isAfter(LocalDate.now(clock))
                || ChronoUnit.DAYS.between(start, end) >= REPORT_DAYS) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ApiErrorCodes.INVALID_REQUEST,
                    "请选择 1970 年至今天之间连续 1 至 " + REPORT_DAYS + " 天");
        }
        if (appId != null) identity.requireApp(appId);
        var versions = budgets.period(start, end, appId);
        var usageByDay = costs.budgetMetrics(start, end, appId).stream()
                .collect(Collectors.toMap(CostMetricsEntity::day, Function.identity()));
        Map<LocalDate, ProviderBillSummaryVO> billsByDay = appId == null
                ? bills.list(start, end, false).stream()
                    .collect(Collectors.toMap(ProviderBillSummaryVO::date, Function.identity()))
                : Map.of();

        var days = new ArrayList<BudgetExecutionDayVO>();
        int enabledDays = 0;
        var planned = BigDecimal.ZERO;
        for (var date = end; !date.isBefore(start); date = date.minusDays(1)) {
            var policy = effective(versions, date);
            if (policy != null && policy.enabled()) {
                enabledDays++;
                planned = planned.add(policy.dailyCny());
            }
            var metrics = usageByDay.get(date);
            var bill = billsByDay.get(date);
            var confirmed = bill == null || bill.confirmedCny() == null ? null : new BigDecimal(bill.confirmedCny());
            days.add(new BudgetExecutionDayVO(date, settings(policy),
                    usage(metrics == null ? null : metrics.estimatedCny(), policy), usage(confirmed, policy),
                    metrics == null ? 0 : metrics.estimated(), metrics == null ? 0 : metrics.missing(),
                    metrics == null ? 0 : metrics.pending(), bill == null ? null : bill.version()));
        }
        return new BudgetExecutionVO(start, end, appId, enabledDays, enabledDays == 0 ? null : decimal(planned),
                summarize(days, BudgetExecutionDayVO::estimated),
                appId == null ? summarize(days, BudgetExecutionDayVO::confirmed) : null, days);
    }

    // 使用率以有金额且启用预算的日期为准，累计超支只加各日正差额，不跨日抵消。
    static BudgetPeriodVO summarize(List<BudgetExecutionDayVO> days, Function<BudgetExecutionDayVO, BudgetUsageVO> basis) {
        int compared = 0;
        int overDays = 0;
        var budget = BigDecimal.ZERO;
        var amount = BigDecimal.ZERO;
        var over = BigDecimal.ZERO;
        for (var day : days) {
            var item = basis.apply(day);
            if (item.remainingCny() == null) continue;
            compared++;
            budget = budget.add(new BigDecimal(day.budget().dailyCny()));
            amount = amount.add(new BigDecimal(item.amountCny()));
            var remaining = new BigDecimal(item.remainingCny());
            if (remaining.signum() < 0) {
                overDays++;
                over = over.subtract(remaining);
            }
        }
        if (compared == 0) return new BudgetPeriodVO(0, null, null, null, 0, null);
        var percent = amount.movePointRight(2).divide(budget, 2, RoundingMode.DOWN);
        return new BudgetPeriodVO(compared, decimal(budget), decimal(amount), percent.toPlainString(),
                overDays, decimal(over));
    }
}
