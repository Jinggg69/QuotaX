package com.quotax.server.providerbilling;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

import com.quotax.common.ApiErrorCodes;
import com.quotax.common.QuotaConstants;
import com.quotax.pojo.dto.ProviderBillDTO;
import com.quotax.pojo.dto.ProviderBillLineDTO;
import com.quotax.pojo.dto.ProviderBillReviewDTO;
import com.quotax.pojo.entity.ProviderBillEntity;
import com.quotax.pojo.entity.ProviderBillLineEntity;
import com.quotax.pojo.entity.ProviderUsageEntity;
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
        validateRange(day, day);
        if (!day.isBefore(LocalDate.now(clock))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ApiErrorCodes.INVALID_REQUEST, "仅可导入已结束的上海自然日账单");
        }
        Map<String, ProviderBillLineDTO> input = new TreeMap<>();
        for (var line : bill.lines()) {
            var normalized = new ProviderBillLineDTO(line.modelName(), decimal(new BigDecimal(line.billedCny())),
                    line.inputTokens(), line.outputTokens());
            if (input.put(line.modelName(), normalized) != null) {
                throw new ApiException(HttpStatus.BAD_REQUEST, ApiErrorCodes.INVALID_REQUEST, "同一模型只能提交一条汇总");
            }
        }
        mapper.lockDay(day);
        int version = mapper.current(day);
        var previous = mapper.lines(day, version);
        if (version > 0 && input.equals(billed(previous))) {
            return report(mapper.find(day, version), previous);
        }
        if (!Objects.equals(bill.replacesVersion(), version == 0 ? null : Integer.valueOf(version))) {
            throw conflict("账单已变更，请核对当前版本后再更正");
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
        var rows = snapshot(day, billed(previous), previous);
        return rows.equals(previous) ? report(mapper.find(day, version), previous)
                : save(day, version, operator, RECHECK_OPERATION, rows);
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
        var rows = mapper.currentLines(start, end).stream()
                .collect(Collectors.groupingBy(ProviderBillLineEntity::billDay));
        return mapper.bills(start, end).stream()
                .map(bill -> report(bill, rows.getOrDefault(bill.billDay(), List.of())))
                .filter(bill -> !openOnly || bill.openCount() > 0)
                .map(bill -> new ProviderBillSummaryVO(bill.date(), bill.version(), bill.openCount(),
                        bill.billedCny(), bill.confirmedCny())).toList();
    }

    // 账期与成本报表支持相同的年份范围。
    private static void validateRange(LocalDate start, LocalDate end) {
        if (start.getYear() < 1970 || end.getYear() > 2038 || start.isAfter(end)
                || ChronoUnit.DAYS.between(start, end) >= MAX_DAYS) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ApiErrorCodes.INVALID_REQUEST,
                    "请在 1970 至 2038 年内选择连续 1 至 " + MAX_DAYS + " 天");
        }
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

    // 按模型合并两侧全集，证据未变化的模型沿用复核结果。
    private List<ProviderBillLineEntity> snapshot(LocalDate day, Map<String, ProviderBillLineDTO> input,
                                                   List<ProviderBillLineEntity> previous) {
        Map<String, ProviderUsageEntity> local = new HashMap<>();
        mapper.usage(day.atStartOfDay(QuotaConstants.BOOKING_ZONE).toInstant(),
                day.plusDays(1).atStartOfDay(QuotaConstants.BOOKING_ZONE).toInstant())
                .forEach(row -> local.put(row.modelName(), row));
        Set<String> models = new TreeSet<>(input.keySet());
        models.addAll(local.keySet());
        Map<String, ProviderBillLineEntity> old = new HashMap<>();
        previous.forEach(row -> old.put(row.modelName(), row));
        List<ProviderBillLineEntity> rows = new ArrayList<>();
        for (String model : models) {
            var bill = input.get(model);
            var usage = local.getOrDefault(model, new ProviderUsageEntity(model, 0, 0, 0, null, null, null));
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
