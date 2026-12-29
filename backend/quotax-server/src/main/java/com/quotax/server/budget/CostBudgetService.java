package com.quotax.server.budget;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

import com.quotax.common.ApiErrorCodes;
import com.quotax.common.MessageConstants.Event;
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
import com.quotax.server.identity.IdentityService;
import com.quotax.server.message.MessageOutbox;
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
    private final IdentityService identity;
    private final MessageOutbox outbox;
    private final Clock clock;
    private final boolean autoScanEnabled;

    // 复用应用与成本校验规则，注入与预算共用事务的消息服务。
    CostBudgetService(CostBudgetMapper mapper, CostAnalysisService costs, ProviderBillService bills, Clock clock,
                      IdentityService identity, MessageOutbox outbox,
                      @Value("${quotax.cost-budget.scan-enabled:true}") boolean autoScanEnabled) {
        this.mapper = mapper;
        this.costs = costs;
        this.bills = bills;
        this.identity = identity;
        this.outbox = outbox;
        this.clock = clock.withZone(QuotaConstants.BOOKING_ZONE);
        this.autoScanEnabled = autoScanEnabled;
    }

    // 查询共享或单应用的历史报表，不因查看报表生成通知。
    @Transactional(readOnly = true)
    public BudgetReportVO report(LocalDate date, String appId) {
        if (appId != null) identity.requireApp(appId);
        var day = checkedDate(date);
        return daily(day, appId, mapper.policy(day, appId), false, mapper.policy(LocalDate.now(clock), appId).enabled());
    }

    // 多取一条旧版本作为对比依据和下一页起点，新增版本不会导致翻页重复。
    @Transactional(readOnly = true)
    public CostBudgetHistoryVO history(Integer throughVersion, String appId) {
        if (appId != null) identity.requireApp(appId);
        if (throughVersion != null && throughVersion < 1) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ApiErrorCodes.INVALID_REQUEST, "预算版本无效");
        }
        var rows = mapper.history(throughVersion == null ? Integer.MAX_VALUE : throughVersion, PAGE_SIZE + 1, appId);
        var changes = new ArrayList<CostBudgetChangeVO>();
        for (int i = 0; i < rows.size() && i < PAGE_SIZE; i++) {
            var before = i + 1 < rows.size() ? rows.get(i + 1) : null;
            changes.add(new CostBudgetChangeVO(settings(rows.get(i)),
                    before == null ? null : decimal(before.dailyCny()),
                    before == null ? null : before.warningPercent(), before == null ? null : before.enabled()));
        }
        return new CostBudgetHistoryVO(changes, rows.size() > PAGE_SIZE ? rows.get(PAGE_SIZE).version() : null);
    }

    // 锁定后按范围校验旧版本，全局分配新版本，重复保存相同配置保持幂等。
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public BudgetReportVO save(String operator, CostBudgetDTO request, String appId) {
        mapper.lock();
        if (appId != null) identity.requireApp(appId);
        LocalDate day = LocalDate.now(clock);
        var policy = mapper.policy(day, appId);
        var amount = new BigDecimal(request.dailyCny());
        if (policy.dailyCny().compareTo(amount) != 0 || policy.warningPercent() != request.warningPercent()
                || policy.enabled() != request.enabled()) {
            if (request.version() != policy.version()) {
                throw new ApiException(HttpStatus.CONFLICT, ApiErrorCodes.COST_BUDGET_CONFLICT,
                        "预算已变更，请刷新后再设置");
            }
            policy = new CostBudgetEntity(mapper.nextVersion(), day, amount, request.warningPercent(),
                    request.enabled(), operator, clock.instant(), appId);
            mapper.save(policy);
        }
        return daily(day, appId, policy, true, policy.enabled());
    }

    // 手动补查使用所选范围的当日规则，该范围已暂停时只刷新报表。
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public BudgetReportVO check(LocalDate date, String appId) {
        mapper.lock();
        if (appId != null) identity.requireApp(appId);
        var day = checkedDate(date);
        return daily(day, appId, mapper.policy(day, appId), true, mapper.policy(LocalDate.now(clock), appId).enabled());
    }

    // 每个范围独立启停，批量检查近期结算。只有共享预算检查供应商确认费用。
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public void scan() {
        mapper.lock();
        LocalDate today = LocalDate.now(clock);
        LocalDate start = today.minusDays(CONFIRMATION_DAYS);
        Map<String, List<CostBudgetEntity>> scopes = new HashMap<>();
        for (var policy : mapper.policies(start, today)) {
            scopes.computeIfAbsent(policy.appId(), ignored -> new ArrayList<>()).add(policy);
        }
        scopes.values().removeIf(versions -> !versions.getFirst().enabled());
        if (scopes.isEmpty()) return;
        var history = mapper.thresholds(start, today).stream()
                .collect(Collectors.groupingBy(CostAlertThresholdEntity::version));
        boolean applications = scopes.keySet().stream().anyMatch(Objects::nonNull);
        for (var row : costs.budgetEstimates(today.minusDays(ESTIMATE_DAYS - 1), today, applications)) {
            var policy = effective(scopes.get(row.appId()), row.day());
            if (policy != null) evaluate(row.day(), policy, Basis.ESTIMATED, row.amount(), null,
                    history.getOrDefault(policy.version(), List.of()));
        }
        if (!scopes.containsKey(null)) return;
        for (var bill : bills.list(start, today.minusDays(1), false)) {
            if (bill.confirmedCny() == null) continue;
            var policy = effective(scopes.get(null), bill.date());
            if (policy != null) evaluate(bill.date(), policy, Basis.CONFIRMED, new BigDecimal(bill.confirmedCny()),
                    bill.version(), history.getOrDefault(policy.version(), List.of()));
        }
    }

    // 版本按生效日倒序排列，早于首次设置的费用不追溯触发。
    static CostBudgetEntity effective(List<CostBudgetEntity> versions, LocalDate day) {
        if (versions == null) return null;
        return versions.stream().filter(p -> !p.effectiveDay().isAfter(day)).findFirst().orElse(null);
    }

    // 单应用仅计入自身估算，整日确认费用只用于共享预算，不按比例分摊。
    private BudgetReportVO daily(LocalDate day, String appId, CostBudgetEntity policy,
                                 boolean notify, boolean monitoringEnabled) {
        var metrics = costs.budgetMetrics(day, day, appId).stream().findFirst().orElse(null);
        var bill = appId == null ? bills.list(day, day, false).stream().findFirst().orElse(null) : null;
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
                metrics == null ? 0 : metrics.pending(), billVersion, monitoringEnabled, autoScanEnabled, appId);
    }

    // 预算报表和变更记录统一输出真实版本及金额，不向运营展示内部锁行。
    static CostBudgetVO settings(CostBudgetEntity policy) {
        return policy == null || policy.version() == 0 ? null : new CostBudgetVO(policy.version(), policy.effectiveDay(),
                decimal(policy.dailyCny()), policy.warningPercent(), policy.enabled(), policy.operatorName(), policy.updatedAt());
    }

    // 金额直接与精确阈值比较，使用率仅作展示，向下截断避免提前显示为达标。
    static BudgetUsageVO usage(BigDecimal amount, CostBudgetEntity policy) {
        if (amount == null || policy == null || !policy.enabled()) {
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

    // 首次越线时原子保存预警、来源和消息，重复扫描不再入队。
    private void evaluate(LocalDate day, CostBudgetEntity policy, Basis basis, BigDecimal amount, Integer billVersion,
                          List<CostAlertThresholdEntity> history) {
        if (!policy.enabled() || amount == null) return;
        var level = level(amount, policy);
        if (level == null) return;
        int threshold = level == Level.LIMIT ? LIMIT_PERCENT : policy.warningPercent();
        if (history.stream().anyMatch(row -> row.day().equals(day) && row.version() == policy.version()
                && row.basis() == basis && row.threshold() >= threshold)) return;
        String id = UUID.randomUUID().toString();
        mapper.alert(new CostAlertEntity(id, day, policy.version(), basis,
                level, threshold, amount, billVersion, clock.instant()));
        if (basis == Basis.ESTIMATED) {
            var sources = costs.alertSources(day, policy.appId());
            if (!sources.isEmpty()) mapper.addSources(id, sources);
        }
        outbox.enqueue(Event.COST_ALERT, id);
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
    static String decimal(BigDecimal amount) {
        return amount == null ? null : amount.stripTrailingZeros().toPlainString();
    }

}
