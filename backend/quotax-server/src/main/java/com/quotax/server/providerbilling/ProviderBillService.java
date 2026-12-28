package com.quotax.server.providerbilling;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

import com.quotax.common.ApiErrorCodes;
import com.quotax.common.QuotaConstants;
import com.quotax.pojo.dto.ProviderBillBatchDTO;
import com.quotax.pojo.dto.ProviderBillBatchRecheckDTO;
import com.quotax.pojo.dto.ProviderBillDTO;
import com.quotax.pojo.dto.ProviderBillLineDTO;
import com.quotax.pojo.dto.ProviderBillReviewDTO;
import com.quotax.pojo.entity.ProviderBillEntity;
import com.quotax.pojo.entity.ProviderBillLineEntity;
import com.quotax.pojo.entity.ProviderUsageEntity;
import com.quotax.pojo.vo.ProviderBillAuditVO;
import com.quotax.pojo.vo.ProviderBillBatchRecheckVO;
import com.quotax.pojo.vo.ProviderBillBatchVO;
import com.quotax.pojo.vo.ProviderBillIssueVO;
import com.quotax.pojo.vo.ProviderBillSummaryVO;
import com.quotax.pojo.vo.ProviderBillVO;
import com.quotax.server.web.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.quotax.common.ProviderBillConstants.*;
import static com.quotax.server.providerbilling.ProviderBillComparison.*;

@Service
public class ProviderBillService {
    private final ProviderBillMapper mapper;
    private final Clock clock;

    // 注入账单存储和上海业务时钟。
    ProviderBillService(ProviderBillMapper mapper, Clock clock) {
        this.mapper = mapper;
        this.clock = clock;
    }

    // 同日同内容幂等，更正必须明确指定被替换的当前版本。
    @Transactional
    public ProviderBillVO upload(String operator, ProviderBillDTO bill) {
        LocalDate day = bill.date();
        var input = normalize(bill);
        mapper.lockDay(day);
        return applyLocked(operator, day, bill.replacesVersion(), input, mapper.current(day));
    }

    // 整批校验后按日期顺序加锁，在首次快照读之前取得所有日锁，避免并发导入读到过期版本。
    @Transactional
    public ProviderBillBatchVO uploadBatch(String operator, ProviderBillBatchDTO batch) {
        var days = new TreeMap<LocalDate, Map<String, ProviderBillLineDTO>>();
        for (var bill : batch.bills()) {
            if (bill.replacesVersion() != null || bill.lines().isEmpty()) {
                throw invalid(bill.date() + " 请通过单日操作更正或确认空账单");
            }
            if (days.put(bill.date(), normalize(bill)) != null) {
                throw invalid(bill.date() + " 重复，请合并为一份日账单");
            }
        }
        if (days.isEmpty() || ChronoUnit.DAYS.between(days.firstKey(), days.lastKey()) >= MAX_BATCH_DAYS) {
            throw invalid("批量导入日期范围须在 1 至 " + MAX_BATCH_DAYS + " 天内");
        }
        days.keySet().forEach(mapper::lockDay);
        var results = new ArrayList<ProviderBillSummaryVO>();
        int imported = 0;
        for (var entry : days.entrySet()) {
            LocalDate day = entry.getKey();
            int version = mapper.current(day);
            var result = applyLocked(operator, day, null, entry.getValue(), version);
            results.add(summary(result));
            if (version == 0) {
                imported++;
            }
        }
        return new ProviderBillBatchVO(imported, days.size() - imported, results);
    }

    // 只接收完整上海账单日，将同模型的金额转换成可精确比较的格式。
    private Map<String, ProviderBillLineDTO> normalize(ProviderBillDTO bill) {
        LocalDate day = bill.date();
        validateRange(day, day);
        if (!day.isBefore(LocalDate.now(clock))) {
            throw invalid(day + " 仅可导入已结束的上海自然日账单");
        }
        Map<String, ProviderBillLineDTO> input = new TreeMap<>();
        for (var line : bill.lines()) {
            var normalized = new ProviderBillLineDTO(line.modelName(), decimal(new BigDecimal(line.billedCny())),
                    line.inputTokens(), line.outputTokens());
            if (input.put(line.modelName(), normalized) != null) {
                throw invalid(day + " 同一模型只能提交一条汇总");
            }
        }
        return input;
    }

    // 持有日锁后复用相同账单，仅允许明确指定当前版本的单日更正覆盖旧内容。
    private ProviderBillVO applyLocked(String operator, LocalDate day, Integer replacesVersion,
                                       Map<String, ProviderBillLineDTO> input, int version) {
        List<ProviderBillLineEntity> previous = version == 0 ? List.of() : mapper.lines(day, version);
        if (version > 0 && input.equals(billed(previous))) {
            return report(mapper.find(day, version), previous);
        }
        if (!Objects.equals(replacesVersion, version == 0 ? null : Integer.valueOf(version))) {
            throw conflict(day + " 账单已变更，请核对当前版本后再更正");
        }
        return save(day, version, operator, version == 0 ? IMPORT : CORRECT, snapshot(day, input, previous));
    }

    // 按上海调用日重读计量依据，重复核对不新增相同版本。
    @Transactional
    public ProviderBillVO recheck(String operator, LocalDate day) {
        validateRange(day, day);
        mapper.lockDay(day);
        int version = current(day);
        var previous = mapper.lines(day, version);
        return recheckLocked(operator, mapper.find(day, version), previous, usage(day, day));
    }

    // 按日期顺序取得同一批日锁，先核对全部版本，再刷新选中日期，任一冲突整批回滚。
    @Transactional
    public ProviderBillBatchRecheckVO recheckBatch(String operator, ProviderBillBatchRecheckDTO batch) {
        var selected = new TreeMap<LocalDate, Integer>();
        for (var bill : batch.bills()) {
            if (selected.put(bill.date(), bill.version()) != null) {
                throw invalid(bill.date() + " 重复，请每个日期只选择一次");
            }
        }
        if (selected.isEmpty() || selected.size() > MAX_BATCH_DAYS) {
            throw invalid("每次请选择 1 至 " + MAX_BATCH_DAYS + " 份账单");
        }
        LocalDate start = selected.firstKey();
        LocalDate end = selected.lastKey();
        validateClosedRange(start, end);
        selected.keySet().forEach(mapper::lockDay);
        var bills = mapper.bills(start, end).stream().collect(Collectors.toMap(ProviderBillEntity::billDay, b -> b));
        for (var entry : selected.entrySet()) {
            var bill = bills.get(entry.getKey());
            if (bill == null || bill.version() != entry.getValue()) {
                throw conflict(entry.getKey() + " 的账单版本已失效，整批未更新，请重新检查账期");
            }
        }
        var previous = currentLines(start, end);
        var local = dailyUsage(start, end);
        var results = new ArrayList<ProviderBillSummaryVO>();
        int updated = 0;
        for (var day : selected.keySet()) {
            var bill = bills.get(day);
            var result = recheckLocked(operator, bill, previous.getOrDefault(day, List.of()),
                    local.getOrDefault(day, List.of()));
            if (result.version() != bill.version()) updated++;
            results.add(summary(result));
        }
        return new ProviderBillBatchRecheckVO(updated, selected.size() - updated, results);
    }

    // 从持锁版本还原供应商明细，只重算本地依据，证据相同则沿用原版本及复核记录。
    private ProviderBillVO recheckLocked(String operator, ProviderBillEntity bill,
                                         List<ProviderBillLineEntity> previous, List<ProviderUsageEntity> local) {
        var rows = snapshot(bill.billDay(), billed(previous), previous, local);
        return rows.equals(previous) ? report(bill, previous)
                : save(bill.billDay(), bill.version(), operator, RECHECK_OPERATION, rows);
    }

    // 以当前已发布版本为准，一次取回账期内的所有明细。
    private Map<LocalDate, List<ProviderBillLineEntity>> currentLines(LocalDate start, LocalDate end) {
        return mapper.currentLines(start, end).stream()
                .collect(Collectors.groupingBy(ProviderBillLineEntity::billDay));
    }

    // 账期检查和重核共用按日分组的本地计量记录。
    private Map<LocalDate, List<ProviderUsageEntity>> dailyUsage(LocalDate start, LocalDate end) {
        return usage(start, end).stream().collect(Collectors.groupingBy(ProviderUsageEntity::billDay));
    }

    // 只接受已结束的上海自然日，避免把当天仍在产生的用量用于整日核对。
    private void validateClosedRange(LocalDate start, LocalDate end) {
        validateRange(start, end);
        if (!end.isBefore(LocalDate.now(clock))) {
            throw invalid("只能检查已结束的上海自然日");
        }
    }

    // 仅接受基于当前证据的复核，幂等重试保留首次操作人及时间。
    @Transactional
    public ProviderBillVO review(String operator, LocalDate day, ProviderBillReviewDTO review) {
        validateRange(day, day);
        mapper.lockDay(day);
        int version = current(day);
        if (review.version() != version) {
            throw conflict("账单版本已变更，请重新查询");
        }
        var rows = mapper.lines(day, version);
        var row = rows.stream().filter(line -> line.modelName().equals(review.modelName()))
                .findFirst().orElseThrow(ProviderBillService::notFound);
        String reason = review.reason().strip();
        if (operator.equals(row.reviewedBy()) && reason.equals(row.reason())) {
            return report(mapper.find(day, version), rows);
        }
        if (compare(row).status() != Status.OPEN || row.pending() > 0) {
            throw conflict("仅可复核没有未终态调用的未处理差异");
        }
        if (!rows.equals(snapshot(day, billed(rows), rows))) {
            throw conflict("本地用量已变化，请先重新核对");
        }
        if (mapper.review(day, version, row.modelName(), operator, reason, clock.instant()) != 1) {
            throw conflict("该差异已处理");
        }
        return get(day, version);
    }

    // 使用与详情一致的核对规则筛选当前版本，避免历史差异重复进入待办。
    @Transactional(readOnly = true)
    public List<ProviderBillSummaryVO> list(LocalDate start, LocalDate end, boolean openOnly) {
        validateRange(start, end);
        var rows = currentLines(start, end);
        return mapper.bills(start, end).stream()
                .map(bill -> report(bill, rows.getOrDefault(bill.billDay(), List.of())))
                .filter(bill -> !openOnly || bill.openCount() > 0)
                .map(ProviderBillService::summary).toList();
    }

    // 一致快照内只读检查完整账期，不创建日键、不更新复核记录，也不将无调用的空白日计为漏账。
    @Transactional(readOnly = true)
    public ProviderBillAuditVO audit(LocalDate start, LocalDate end) {
        validateClosedRange(start, end);
        var local = dailyUsage(start, end);
        var versions = mapper.bills(start, end).stream()
                .collect(Collectors.toMap(ProviderBillEntity::billDay, ProviderBillEntity::version));
        var lines = currentLines(start, end);
        var issues = new ArrayList<ProviderBillIssueVO>();
        for (LocalDate day = end; !day.isBefore(start); day = day.minusDays(1)) {
            var usage = local.getOrDefault(day, List.of());
            Integer version = versions.get(day);
            if (version == null && usage.isEmpty()) continue;
            var saved = lines.getOrDefault(day, List.of());
            List<String> models;
            AuditIssue issue;
            if (version == null) {
                issue = AuditIssue.MISSING;
                models = usage.stream().map(ProviderUsageEntity::modelName).sorted().toList();
            } else {
                models = changedModels(saved, snapshot(day, billed(saved), saved, usage));
                issue = AuditIssue.CHANGED;
                if (models.isEmpty()) {
                    issue = AuditIssue.OPEN;
                    models = saved.stream().filter(row -> compare(row).status() == Status.OPEN)
                            .map(ProviderBillLineEntity::modelName).toList();
                    if (models.isEmpty()) continue;
                }
            }
            issues.add(new ProviderBillIssueVO(day, issue, version,
                    usage.stream().mapToLong(ProviderUsageEntity::settled).sum(),
                    usage.stream().mapToLong(ProviderUsageEntity::pending).sum(), models));
        }
        return new ProviderBillAuditVO(start, end, local.size(), versions.size(), issues);
    }

    // 比较原始核对证据和重算结果，包含新增、变更及所有调用被释放后消失的模型。
    private static List<String> changedModels(List<ProviderBillLineEntity> saved,
                                               List<ProviderBillLineEntity> refreshed) {
        var prior = saved.stream().collect(Collectors.toMap(ProviderBillLineEntity::modelName, row -> row));
        var changed = new TreeSet<>(prior.keySet());
        for (var row : refreshed) {
            if (row.equals(prior.get(row.modelName()))) {
                changed.remove(row.modelName());
            } else {
                changed.add(row.modelName());
            }
        }
        return List.copyOf(changed);
    }

    // 批量回执与账单列表使用相同的每日报表口径。
    private static ProviderBillSummaryVO summary(ProviderBillVO bill) {
        return new ProviderBillSummaryVO(bill.date(), bill.version(), bill.openCount(),
                bill.billedCny(), bill.confirmedCny());
    }

    // 账期与成本报表支持相同的年份范围。
    private static void validateRange(LocalDate start, LocalDate end) {
        if (start.getYear() < 1970 || end.getYear() > 2038 || start.isAfter(end)
                || ChronoUnit.DAYS.between(start, end) >= MAX_DAYS) {
            throw invalid("请在 1970 至 2038 年内选择连续 1 至 " + MAX_DAYS + " 天");
        }
    }

    // 返回账期或明细格式错误，交由事务统一回滚。
    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, ApiErrorCodes.INVALID_REQUEST, message);
    }

    // 从同一事务快照读取账单版本和核对明细。
    @Transactional(readOnly = true)
    public ProviderBillVO get(LocalDate day, Integer version) {
        validateRange(day, day);
        int target = version == null ? current(day) : version;
        var bill = mapper.find(day, target);
        if (bill == null) {
            throw notFound();
        }
        return report(bill, mapper.lines(day, target));
    }

    // 以半开区间查询调用，最长 90 天的上海账期内至多有一次历史时区偏移切换。
    private List<ProviderUsageEntity> usage(LocalDate start, LocalDate end) {
        var from = start.atStartOfDay(QuotaConstants.BOOKING_ZONE);
        var until = end.plusDays(1).atStartOfDay(QuotaConstants.BOOKING_ZONE);
        var change = QuotaConstants.BOOKING_ZONE.getRules().nextTransition(from.toInstant());
        var changeAt = change == null || !change.getInstant().isBefore(until.toInstant())
                ? until.toInstant() : change.getInstant();
        return mapper.usage(from.toInstant(), until.toInstant(), changeAt,
                from.getOffset().getTotalSeconds(), until.getOffset().getTotalSeconds());
    }

    // 单日导入、复核和重新核对使用同一套本地计量口径。
    private List<ProviderBillLineEntity> snapshot(LocalDate day, Map<String, ProviderBillLineDTO> input,
                                                  List<ProviderBillLineEntity> previous) {
        return snapshot(day, input, previous, usage(day, day));
    }

    // 按模型合并两侧全集，证据未变化的模型沿用复核结果。
    private static List<ProviderBillLineEntity> snapshot(LocalDate day, Map<String, ProviderBillLineDTO> input,
                                                         List<ProviderBillLineEntity> previous,
                                                         List<ProviderUsageEntity> usageRows) {
        Map<String, ProviderUsageEntity> local = new HashMap<>();
        usageRows.forEach(row -> local.put(row.modelName(), row));
        Set<String> models = new TreeSet<>(input.keySet());
        models.addAll(local.keySet());
        Map<String, ProviderBillLineEntity> old = new HashMap<>();
        previous.forEach(row -> old.put(row.modelName(), row));
        List<ProviderBillLineEntity> rows = new ArrayList<>();
        for (String model : models) {
            var bill = input.get(model);
            var usage = local.getOrDefault(model, new ProviderUsageEntity(day, model, 0, 0, 0, null, null, null));
            var prior = old.get(model);
            var row = new ProviderBillLineEntity(day, model,
                    bill == null ? null : new BigDecimal(bill.billedCny()).setScale(AMOUNT_SCALE),
                    bill == null ? null : new BigDecimal(bill.inputTokens()),
                    bill == null ? null : new BigDecimal(bill.outputTokens()),
                    usage.settled(), usage.pending(), usage.incomplete(), usage.estimatedCny(),
                    usage.inputTokens(), usage.outputTokens(), null, null, null);
            rows.add(prior != null && sameEvidence(row, prior) ? prior : row);
        }
        return rows;
    }

    // 排除人工复核字段后比较两侧金额、用量和完整性。
    private static boolean sameEvidence(ProviderBillLineEntity row, ProviderBillLineEntity prior) {
        return row.equals(new ProviderBillLineEntity(prior.billDay(), prior.modelName(), prior.billedCny(), prior.billedInput(),
                prior.billedOutput(), prior.settled(), prior.pending(), prior.incomplete(), prior.estimatedCny(),
                prior.localInput(), prior.localOutput(), null, null, null));
    }

    // 从旧快照还原标准化供应商输入，不把仅本地存在的模型加入账单。
    private static Map<String, ProviderBillLineDTO> billed(List<ProviderBillLineEntity> rows) {
        Map<String, ProviderBillLineDTO> input = new TreeMap<>();
        for (var row : rows) {
            if (row.billedCny() != null) {
                input.put(row.modelName(), new ProviderBillLineDTO(row.modelName(), decimal(row.billedCny()),
                        decimal(row.billedInput()), decimal(row.billedOutput())));
            }
        }
        return input;
    }

    // 原子发布完整快照，不修改内部流水、调用状态或原成本。
    private ProviderBillVO save(LocalDate day, int version, String operator, String operation,
                                List<ProviderBillLineEntity> rows) {
        var bill = new ProviderBillEntity(day, version + 1, operation, operator, clock.instant());
        mapper.insert(bill);
        if (!rows.isEmpty()) {
            mapper.insertLines(bill, rows);
        }
        mapper.publish(bill);
        return get(day, bill.version());
    }

    // 未导入的日期不展示虚构的核对结果。
    private int current(LocalDate day) {
        Integer version = mapper.current(day);
        if (version == null || version == 0) {
            throw notFound();
        }
        return version;
    }

    // 返回账单或模型明细缺失错误。
    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, ApiErrorCodes.PROVIDER_BILL_NOT_FOUND, "未找到供应商账单或明细");
    }

    // 统一版本和复核冲突响应。
    private static ApiException conflict(String message) {
        return new ApiException(HttpStatus.CONFLICT, ApiErrorCodes.PROVIDER_BILL_CONFLICT, message);
    }
}
