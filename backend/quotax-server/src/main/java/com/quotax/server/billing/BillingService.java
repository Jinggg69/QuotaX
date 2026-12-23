package com.quotax.server.billing;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.quotax.common.ApiErrorCodes;
import com.quotax.common.BillingConstants;
import com.quotax.common.QuotaConstants;
import com.quotax.pojo.dto.AppDayTotalDTO;
import com.quotax.pojo.entity.DailyStatementEntity;
import com.quotax.pojo.entity.StatementLineEntity;
import com.quotax.pojo.vo.AppTotalVO;
import com.quotax.pojo.vo.BillLineVO;
import com.quotax.pojo.vo.BillVO;
import com.quotax.pojo.vo.CallVO;
import com.quotax.pojo.vo.OverviewVO;
import com.quotax.pojo.vo.SpendingVO;
import com.quotax.pojo.vo.UsageVO;
import com.quotax.server.gateway.CallService;
import com.quotax.server.cost.ModelCostService;
import com.quotax.server.web.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class BillingService {
    private static final Logger log = LoggerFactory.getLogger(BillingService.class);

    private final BillingMapper mapper;
    private final CallService callService;
    private final TransactionTemplate transactionTemplate;
    private final ModelCostService costs;
    private final Clock clock;
    private final boolean enabled;

    // 注入账单持久化、调用与成本查询、事务模板、入账时钟与定时出账开关。
    public BillingService(BillingMapper mapper, CallService callService, TransactionTemplate transactionTemplate,
                          Clock clock, ModelCostService costs, @Value("${quotax.billing.enabled:true}") boolean enabled) {
        this.mapper = mapper;
        this.callService = callService;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
        this.costs = costs;
        this.enabled = enabled;
    }

    // 在同一只读快照内分别以发起日统计调用、以入账日汇总实扣。
    @Transactional(readOnly = true)
    public OverviewVO overview() {
        LocalDate day = today();
        long calls = mapper.countCalls(day.atStartOfDay(QuotaConstants.BOOKING_ZONE).toInstant(),
                day.plusDays(1).atStartOfDay(QuotaConstants.BOOKING_ZONE).toInstant());
        long pending = mapper.countByStatus(CallVO.Status.PENDING_REVIEW.name());
        var spending = mapper.spending(QuotaConstants.SHARED_ACCOUNT_ID, QuotaConstants.SETTLE_ACTION,
                        day.minusDays(BillingConstants.OVERVIEW_DAYS - 1), day).stream()
                .map(row -> new SpendingVO(row.bookDay(), row.appId(), row.chargedPoints().toPlainString()))
                .toList();
        return new OverviewVO(day, calls, pending, spending, usage(null, null, null, BillingConstants.RECENT_CALLS));
    }

    // 按应用、上海发起日及状态查询用量，限制管理台列表长度。
    public List<UsageVO> usage(String appId, LocalDate date, CallVO.Status status) {
        return usage(appId, date, status, BillingConstants.USAGE_MAX_ROWS);
    }

    // 根据展示条数批量查询成本与上游追踪信息，排除业务正文。
    private List<UsageVO> usage(String appId, LocalDate date, CallVO.Status status, int limit) {
        Instant from = date == null ? null : date.atStartOfDay(QuotaConstants.BOOKING_ZONE).toInstant();
        Instant to = date == null ? null : date.plusDays(1).atStartOfDay(QuotaConstants.BOOKING_ZONE).toInstant();
        String app = appId == null || appId.isBlank() ? null : appId;
        var calls = callService.findUsage(app, from, to, status, limit);
        var snapshots = costs.costs(calls);
        return calls.stream()
                .map(call -> new UsageVO(call.appId(), call.routeCode(), call.createdAt(),
                        CallService.toCallVO(call, false), call.providerType(), call.modelName(),
                        call.upstreamResponseId(), call.upstreamModel(), call.finishReason(), call.latencyMs(),
                        snapshots.get(call.requestId())))
                .toList();
    }

    // 查询已生成的日账单列表（含草稿与已发布），按入账日倒序返回。
    public List<BillVO> statements() {
        List<DailyStatementEntity> statements = mapper.findRecentStatements(BillingConstants.STATEMENT_MAX_ROWS);
        if (statements.isEmpty()) {
            return List.of();
        }
        LocalDate newest = statements.getFirst().bookDay();
        LocalDate oldest = statements.getLast().bookDay();
        Map<LocalDate, List<AppTotalVO>> totals = new LinkedHashMap<>();
        for (AppDayTotalDTO total : mapper.findAppTotals(oldest, newest)) {
            totals.computeIfAbsent(total.bookDay(), day -> new ArrayList<>())
                    .add(new AppTotalVO(total.appId(), total.count(), total.inputTokens(), total.outputTokens(),
                            Long.toString(total.chargedPoints())));
        }
        return statements.stream()
                .map(statement -> new BillVO(statement.bookDay(), statement.status(),
                        Long.toString(statement.chargedPoints()),
                        totals.getOrDefault(statement.bookDay(), List.of())))
                .toList();
    }

    // 实时汇总今天（上海时间）已入账的结算扣费，生成不落库的账单预览。
    public BillVO preview() {
        LocalDate today = today();
        return summarize(today, BillingConstants.STATUS_PREVIEW, liveLines(today));
    }

    // 查询指定入账日的账单明细：已出账返回快照，今天返回实时明细，其余日期返回 404。
    public List<BillLineVO> lines(LocalDate bookDay) {
        List<StatementLineEntity> lines;
        if (mapper.findStatement(bookDay) != null) {
            lines = mapper.findLines(bookDay);
        } else if (bookDay.equals(today())) {
            lines = liveLines(bookDay);
        } else {
            throw new ApiException(HttpStatus.NOT_FOUND, ApiErrorCodes.STATEMENT_NOT_FOUND, "该入账日尚未出账");
        }
        return lines.stream().map(BillingService::toLineVO).toList();
    }

    // 为已结束的入账日生成草稿账单，同一天重复执行时直接返回已有账单。
    public BillVO generate(LocalDate bookDay) {
        if (!bookDay.isBefore(today())) {
            throw new ApiException(HttpStatus.CONFLICT, ApiErrorCodes.STATEMENT_DAY_NOT_CLOSED,
                    "只能为已结束的入账日出账");
        }
        if (mapper.findStatement(bookDay) == null) {
            try {
                transactionTemplate.executeWithoutResult(status -> createStatement(bookDay));
            } catch (DuplicateKeyException e) {
                log.info("Statement already generated concurrently bookDay={}", bookDay);
            }
        }
        return statementVO(bookDay);
    }

    // 将对账通过的草稿账单发布为正式账单，已发布或不存在时返回当前状态，供对账模块调用。
    public BillVO publish(LocalDate bookDay) {
        if (mapper.findStatement(bookDay) == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, ApiErrorCodes.STATEMENT_NOT_FOUND, "该入账日尚未出账");
        }
        int updated = mapper.publish(bookDay, BillingConstants.STATUS_DRAFT, BillingConstants.STATUS_PUBLISHED,
                Instant.now(clock).truncatedTo(ChronoUnit.MICROS));
        if (updated > 0) {
            log.info("Statement published bookDay={}", bookDay);
        }
        return statementVO(bookDay);
    }

    // 在事务内按当前结算流水重建草稿账单明细与合计，已发布账单不允许重建，供对账模块调用。
    public BillVO rebuildDraft(LocalDate bookDay) {
        transactionTemplate.executeWithoutResult(status -> {
            DailyStatementEntity existing = mapper.findStatementForUpdate(bookDay);
            if (existing == null) {
                throw new ApiException(HttpStatus.NOT_FOUND, ApiErrorCodes.STATEMENT_NOT_FOUND, "该入账日尚未出账");
            }
            if (!BillingConstants.STATUS_DRAFT.equals(existing.status())) {
                throw new ApiException(HttpStatus.CONFLICT, ApiErrorCodes.RECON_ACTION_NOT_ALLOWED,
                        "仅允许重建草稿状态的日账单");
            }
            mapper.deleteLinesByBookDay(bookDay);
            int inserted = mapper.insertLinesFromLedger(QuotaConstants.SHARED_ACCOUNT_ID,
                    QuotaConstants.SETTLE_ACTION, bookDay);
            mapper.refreshTotals(bookDay);
            mapper.updateGeneratedAt(bookDay, Instant.now(clock).truncatedTo(ChronoUnit.MICROS));
            log.info("Statement draft rebuilt bookDay={} lines={}", bookDay, inserted);
        });
        return statementVO(bookDay);
    }

    // 每天上海时间 00:10 为上一自然日出账，并补出最近几天遗漏的账单。
    @Scheduled(cron = BillingConstants.GENERATE_CRON, zone = BillingConstants.GENERATE_ZONE)
    void scheduledGenerate() {
        if (!enabled) {
            return;
        }
        LocalDate today = today();
        for (int daysAgo = BillingConstants.CATCH_UP_DAYS; daysAgo >= 1; daysAgo--) {
            LocalDate bookDay = today.minusDays(daysAgo);
            try {
                generate(bookDay);
            } catch (RuntimeException e) {
                log.warn("Scheduled statement generation failed bookDay={} error={}",
                        bookDay, e.getClass().getSimpleName());
            }
        }
    }

    // 在事务内插入草稿账单头、写入明细快照并回填合计，同时校验明细合计与结算流水是否一致。
    private void createStatement(LocalDate bookDay) {
        Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
        mapper.insertStatement(new DailyStatementEntity(bookDay, BillingConstants.STATUS_DRAFT, 0, 0, now, null));
        int inserted = mapper.insertLinesFromLedger(QuotaConstants.SHARED_ACCOUNT_ID,
                QuotaConstants.SETTLE_ACTION, bookDay);
        mapper.refreshTotals(bookDay);
        DailyStatementEntity statement = mapper.findStatement(bookDay);
        long ledgerTotal = mapper.sumSettledPoints(QuotaConstants.SHARED_ACCOUNT_ID,
                QuotaConstants.SETTLE_ACTION, bookDay);
        if (statement.chargedPoints() != ledgerTotal) {
            log.warn("Statement total differs from settle ledger bookDay={} statementPoints={} ledgerPoints={}",
                    bookDay, statement.chargedPoints(), ledgerTotal);
        }
        log.info("Statement generated bookDay={} lines={} chargedPoints={}",
                bookDay, inserted, statement.chargedPoints());
    }

    // 读取已出账日期的账单头与按应用分组的合计并转换为响应。
    private BillVO statementVO(LocalDate bookDay) {
        DailyStatementEntity statement = Objects.requireNonNull(mapper.findStatement(bookDay));
        List<AppTotalVO> applications = mapper.findAppTotals(bookDay, bookDay).stream()
                .map(total -> new AppTotalVO(total.appId(), total.count(), total.inputTokens(),
                        total.outputTokens(), Long.toString(total.chargedPoints())))
                .toList();
        return new BillVO(bookDay, statement.status(), Long.toString(statement.chargedPoints()), applications);
    }

    // 实时读取指定入账日的结算明细。
    private List<StatementLineEntity> liveLines(LocalDate bookDay) {
        return mapper.findLiveLines(QuotaConstants.SHARED_ACCOUNT_ID, QuotaConstants.SETTLE_ACTION, bookDay);
    }

    // 将明细按应用分组累加用量与扣费，生成指定状态的账单响应。
    private static BillVO summarize(LocalDate bookDay, String status, List<StatementLineEntity> lines) {
        Map<String, long[]> byApp = new LinkedHashMap<>();
        long total = 0;
        try {
            for (StatementLineEntity line : lines) {
                long[] sums = byApp.computeIfAbsent(line.appId(), app -> new long[4]);
                sums[0] = Math.incrementExact(sums[0]);
                sums[1] = Math.addExact(sums[1], line.inputTokens() == null ? 0 : line.inputTokens());
                sums[2] = Math.addExact(sums[2], line.outputTokens() == null ? 0 : line.outputTokens());
                sums[3] = Math.addExact(sums[3], line.chargedPoints());
                total = Math.addExact(total, line.chargedPoints());
            }
        } catch (ArithmeticException e) {
            throw new IllegalStateException("账单合计超出整数范围", e);
        }
        List<AppTotalVO> applications = byApp.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(entry -> new AppTotalVO(entry.getKey(), entry.getValue()[0], entry.getValue()[1],
                        entry.getValue()[2], Long.toString(entry.getValue()[3])))
                .toList();
        return new BillVO(bookDay, status, Long.toString(total), applications);
    }

    // 将账单明细实体转换为可追溯请求、流水与回执的明细响应。
    private static BillLineVO toLineVO(StatementLineEntity line) {
        return new BillLineVO(line.appId(), line.requestId(), line.ledgerId(), line.providerReceiptId(),
                line.calledAt(), Long.toString(line.chargedPoints()));
    }

    // 按入账时钟取得今天的上海日期。
    private LocalDate today() {
        return LocalDate.now(clock);
    }
}
