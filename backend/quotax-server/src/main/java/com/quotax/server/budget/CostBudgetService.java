package com.quotax.server.budget;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

import com.quotax.common.ApiErrorCodes;
import com.quotax.common.QuotaConstants;
import com.quotax.pojo.dto.CostBudgetDTO;
import com.quotax.pojo.entity.CostAlertEntity;
import com.quotax.pojo.entity.CostAlertThresholdEntity;
import com.quotax.pojo.entity.CostBudgetEntity;
import com.quotax.pojo.vo.BudgetReportVO;
import com.quotax.pojo.vo.BudgetUsageVO;
import com.quotax.pojo.vo.CostBudgetChangeVO;
import com.quotax.pojo.vo.CostBudgetHistoryVO;
import com.quotax.pojo.vo.CostBudgetVO;
import com.quotax.server.cost.CostAnalysisService;
import com.quotax.server.providerbilling.ProviderBillService;
import com.quotax.server.web.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import static com.quotax.common.CostBudgetConstants.*;

@Service
public class CostBudgetService {
    private final CostBudgetMapper mapper;
    private final CostAnalysisService costs;
    private final ProviderBillService bills;
    private final Clock clock;
    private final boolean autoScanEnabled;

    // 复用成本分析的上海调用日和供应商账单的整日确认规则。
    CostBudgetService(CostBudgetMapper mapper, CostAnalysisService costs, ProviderBillService bills, Clock clock,
                      @Value("${quotax.cost-budget.scan-enabled:true}") boolean autoScanEnabled) {
        this.mapper = mapper;
        this.costs = costs;
        this.bills = bills;
        this.clock = clock.withZone(QuotaConstants.BOOKING_ZONE);
        this.autoScanEnabled = autoScanEnabled;
    }

    // 只读查询当天或历史预算，不因查看报表生成通知。
    @Transactional(readOnly = true)
    public BudgetReportVO report(LocalDate date) {
        var day = checkedDate(date);
        return daily(day, mapper.policy(day), false, mapper.policy(LocalDate.now(clock)).enabled());
    }

    // 多取一条旧版本作为对比依据和下一页起点，新增版本不会导致翻页重复。
    @Transactional(readOnly = true)
    public CostBudgetHistoryVO history(Integer throughVersion) {
        if (throughVersion != null && throughVersion < 1) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ApiErrorCodes.INVALID_REQUEST, "预算版本无效");
        }
        var rows = mapper.history(throughVersion == null ? Integer.MAX_VALUE : throughVersion, PAGE_SIZE + 1);
        var changes = new ArrayList<CostBudgetChangeVO>();
        for (int i = 0; i < rows.size() && i < PAGE_SIZE; i++) {
            var before = i + 1 < rows.size() ? rows.get(i + 1) : null;
            changes.add(new CostBudgetChangeVO(settings(rows.get(i)),
                    before == null ? null : decimal(before.dailyCny()),
                    before == null ? null : before.warningPercent(), before == null ? null : before.enabled()));
        }
        return new CostBudgetHistoryVO(changes, rows.size() > PAGE_SIZE ? rows.get(PAGE_SIZE).version() : null);
    }

    // 版本校验防止并发覆盖，同一配置重复保存不改变版本。
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public BudgetReportVO save(String operator, CostBudgetDTO request) {
        mapper.lock();
        LocalDate day = LocalDate.now(clock);
        var policy = mapper.policy(day);
        var amount = new BigDecimal(request.dailyCny());
        if (policy.dailyCny().compareTo(amount) != 0 || policy.warningPercent() != request.warningPercent()
                || policy.enabled() != request.enabled()) {
            if (request.version() != policy.version()) {
                throw new ApiException(HttpStatus.CONFLICT, ApiErrorCodes.COST_BUDGET_CONFLICT,
                        "预算已变更，请刷新后再设置");
            }
            policy = new CostBudgetEntity(policy.version() + 1, day, amount, request.warningPercent(),
                    request.enabled(), operator, clock.instant());
            mapper.save(policy);
        }
        return daily(day, policy, true, policy.enabled());
    }

    // 手动补查历史日期时使用当日规则，全局暂停期间不新建预警。
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public BudgetReportVO check(LocalDate date) {
        mapper.lock();
        var day = checkedDate(date);
        return daily(day, mapper.policy(day), true, mapper.policy(LocalDate.now(clock)).enabled());
    }

    // 定时检查近期结算和迟到的确认账单，跳过从未开启及已经暂停的预算。
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public void scan() {
        mapper.lock();
        LocalDate today = LocalDate.now(clock);
        if (!mapper.policy(today).enabled()) return;
        LocalDate start = today.minusDays(CONFIRMATION_DAYS);
        var policies = mapper.policies(start, today);
        Map<LocalDate, List<CostAlertThresholdEntity>> history = mapper.thresholds(start, today).stream()
                .collect(Collectors.groupingBy(CostAlertThresholdEntity::day));
        for (var row : costs.dailyMetrics(today.minusDays(ESTIMATE_DAYS - 1), today)) {
            if (row.estimatedCny() == null) continue;
            var policy = policies.stream().filter(p -> !p.effectiveDay().isAfter(row.day())).findFirst().orElseThrow();
            evaluate(row.day(), policy, Basis.ESTIMATED, row.estimatedCny(), null,
                    history.getOrDefault(row.day(), List.of()));
        }
        for (var bill : bills.list(start, today.minusDays(1), false)) {
            if (bill.confirmedCny() == null) continue;
            var policy = policies.stream().filter(p -> !p.effectiveDay().isAfter(bill.date())).findFirst().orElseThrow();
            evaluate(bill.date(), policy, Basis.CONFIRMED, new BigDecimal(bill.confirmedCny()), bill.version(),
                    history.getOrDefault(bill.date(), List.of()));
        }
    }

    // 本地估算和整日确认费用分别计算使用率，不相加，也不以零代替未知金额。
    private BudgetReportVO daily(LocalDate day, CostBudgetEntity policy, boolean notify, boolean monitoringEnabled) {
        var metrics = costs.dailyMetrics(day, day).stream().findFirst().orElse(null);
        var bill = bills.list(day, day, false).stream().findFirst().orElse(null);
        var estimate = metrics == null ? null : metrics.estimatedCny();
        var confirmed = bill == null || bill.confirmedCny() == null ? null : new BigDecimal(bill.confirmedCny());
        Integer billVersion = bill == null ? null : bill.version();
        if (notify && monitoringEnabled && policy.enabled()) {
            var history = mapper.thresholds(day, day);
            evaluate(day, policy, Basis.ESTIMATED, estimate, null, history);
            evaluate(day, policy, Basis.CONFIRMED, confirmed, billVersion, history);
        }
        return new BudgetReportVO(day, settings(policy), usage(estimate, policy), usage(confirmed, policy),
                metrics == null ? 0 : metrics.estimated(), metrics == null ? 0 : metrics.missing(),
                metrics == null ? 0 : metrics.pending(), billVersion, monitoringEnabled, autoScanEnabled);
    }

    // 预算报表和变更记录统一输出真实版本及金额，不向运营展示内部锁行。
    private static CostBudgetVO settings(CostBudgetEntity policy) {
        return policy.version() == 0 ? null : new CostBudgetVO(policy.version(), policy.effectiveDay(),
                decimal(policy.dailyCny()), policy.warningPercent(), policy.enabled(), policy.operatorName(), policy.updatedAt());
    }

    // 金额直接与精确阈值比较，使用率仅作展示，向下截断避免提前显示为达标。
    static BudgetUsageVO usage(BigDecimal amount, CostBudgetEntity policy) {
        if (amount == null || !policy.enabled()) {
            return new BudgetUsageVO(decimal(amount), null, null, null);
        }
        var percent = amount.movePointRight(2).divide(policy.dailyCny(), 2, RoundingMode.DOWN);
        return new BudgetUsageVO(decimal(amount), percent.toPlainString(),
                decimal(policy.dailyCny().subtract(amount)), level(amount, policy));
    }

    // 一次越过两条线时只生成预算用尽提醒。
    private static Level level(BigDecimal amount, CostBudgetEntity policy) {
        if (amount.compareTo(policy.dailyCny()) >= 0) return Level.LIMIT;
        var threshold = policy.dailyCny().multiply(BigDecimal.valueOf(policy.warningPercent(), 2));
        return amount.compareTo(threshold) >= 0 ? Level.WARNING : null;
    }

    // 首次越线时原子保存预警和来源，重复扫描不重写证据或重新打开已读项。
    private void evaluate(LocalDate day, CostBudgetEntity policy, Basis basis, BigDecimal amount, Integer billVersion,
                          List<CostAlertThresholdEntity> history) {
        if (!policy.enabled() || amount == null) return;
        var level = level(amount, policy);
        if (level == null) return;
        int threshold = level == Level.LIMIT ? LIMIT_PERCENT : policy.warningPercent();
        if (history.stream().anyMatch(row -> row.version() == policy.version()
                && row.basis() == basis && row.threshold() >= threshold)) return;
        String id = UUID.randomUUID().toString();
        mapper.alert(new CostAlertEntity(id, day, policy.version(), basis,
                level, threshold, amount, billVersion, clock.instant()));
        if (basis == Basis.ESTIMATED) {
            var sources = costs.alertSources(day);
            if (!sources.isEmpty()) mapper.addSources(id, sources);
        }
    }

    // 限定查询与补查的调用日范围。
    private LocalDate checkedDate(LocalDate requested) {
        var today = LocalDate.now(clock);
        var day = Objects.requireNonNullElse(requested, today);
        if (day.getYear() < 1970 || day.isAfter(today)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ApiErrorCodes.INVALID_REQUEST, "请选择 1970 年至今天的日期");
        }
        return day;
    }

    // 保留小额费用精度并避免科学计数法。
    private static String decimal(BigDecimal amount) {
        return amount == null ? null : amount.stripTrailingZeros().toPlainString();
    }

}
