package com.quotax.server.budget;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.util.Comparator;
import java.util.List;

import com.quotax.common.ApiErrorCodes;
import com.quotax.common.CostBudgetConstants.Basis;
import com.quotax.common.CostBudgetConstants.Dimension;
import com.quotax.pojo.dto.ResolveCostAlertDTO;
import com.quotax.pojo.entity.CostAlertSourceEntity;
import com.quotax.pojo.vo.CostAlertDetailVO;
import com.quotax.pojo.vo.CostAlertPageVO;
import com.quotax.pojo.vo.CostAlertSourceVO;
import com.quotax.pojo.vo.CostAlertVO;
import com.quotax.server.identity.IdentityService;
import com.quotax.server.providerbilling.ProviderBillService;
import com.quotax.server.web.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.quotax.common.CostBudgetConstants.PAGE_SIZE;

@Service
public class CostAlertService {
    private final CostAlertMapper mapper;
    private final ProviderBillService bills;
    private final Clock clock;
    private final IdentityService identity;

    // 注入通知、账单、应用校验服务及业务时钟。
    CostAlertService(CostAlertMapper mapper, ProviderBillService bills, Clock clock, IdentityService identity) {
        this.mapper = mapper;
        this.bills = bills;
        this.clock = clock;
        this.identity = identity;
    }

    // 列表计数按所选应用统计，单独返回团队未读数，避免局部筛选覆盖导航角标。
    @Transactional(readOnly = true)
    public CostAlertPageVO alerts(boolean unreadOnly, boolean unresolvedOnly, int page, String appId) {
        if (page < 1) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ApiErrorCodes.INVALID_REQUEST, "页码无效");
        }
        if (appId != null) identity.requireApp(appId);
        long unread = mapper.count(true, false, appId);
        long unresolved = mapper.count(false, true, appId);
        long total = unreadOnly ? unread : unresolvedOnly ? unresolved : mapper.count(false, false, appId);
        return new CostAlertPageVO(total, unread, unresolved, page, PAGE_SIZE,
                mapper.alerts(unreadOnly, unresolvedOnly, PAGE_SIZE, (page - 1L) * PAGE_SIZE, appId),
                appId == null ? unread : unread());
    }

    // 查询运营团队共享的未读通知数。
    public long unread() {
        return mapper.count(true, false, null);
    }

    // 查看明细不改变阅读状态，确认费用只取原账单版本，禁止分摊到应用。
    @Transactional(readOnly = true)
    public CostAlertDetailVO detail(String id) {
        var alert = requireAlert(id);
        var total = new BigDecimal(alert.amountCny());
        var budget = new BigDecimal(alert.dailyCny());
        var threshold = budget.multiply(BigDecimal.valueOf(alert.thresholdPercent(), 2));
        var over = total.subtract(budget).max(BigDecimal.ZERO);
        var note = alert.resolvedAt() == null ? null : mapper.note(id);
        List<CostAlertSourceVO> applications;
        List<CostAlertSourceVO> models;
        if (alert.basis() == Basis.CONFIRMED) {
            var original = bills.get(alert.date(), alert.billVersion());
            applications = List.of();
            models = original.lines().stream()
                    .map(line -> source(line.modelName(), line.modelName(), null, new BigDecimal(line.confirmedCny()), total))
                    .sorted(Comparator.comparing((CostAlertSourceVO item) -> new BigDecimal(item.amountCny())).reversed())
                    .toList();
        } else {
            var rows = mapper.sources(id);
            applications = group(rows, Dimension.APPLICATION, total);
            models = group(rows, Dimension.MODEL, total);
        }
        return new CostAlertDetailVO(alert, threshold.stripTrailingZeros().toPlainString(),
                over.stripTrailingZeros().toPlainString(), note, applications, models);
    }

    // 读取触发时的维度快照，旧预警没有来源明细时保持空列表。
    private static List<CostAlertSourceVO> group(List<CostAlertSourceEntity> rows, Dimension dimension, BigDecimal total) {
        return rows.stream().filter(row -> row.dimension() == dimension)
                .map(row -> source(row.key(), row.displayName(), row.calls(), row.amount(), total)).toList();
    }

    // 排行截断不改变分母，费用和占比均以十进制字符串传输。
    private static CostAlertSourceVO source(String key, String name, Long calls, BigDecimal amount, BigDecimal total) {
        var share = amount.movePointRight(2).divide(total, 2, RoundingMode.HALF_UP);
        return new CostAlertSourceVO(key, name, calls, amount.stripTrailingZeros().toPlainString(), share.toPlainString());
    }

    // 重复阅读同一预警保留首次操作人和时间。
    @Transactional
    public void acknowledge(String id, String operator) {
        if (mapper.acknowledge(id, operator, clock.instant()) == 0) requireAlert(id);
    }

    // 重试同一操作幂等，禁止其他人或不同说明覆盖处置结果。
    @Transactional
    public CostAlertDetailVO resolve(String id, String operator, ResolveCostAlertDTO request) {
        var note = request.note().strip();
        if (mapper.resolve(id, operator, clock.instant(), note) == 0) {
            var current = requireAlert(id);
            if (!operator.equals(current.resolvedBy()) || !note.equals(mapper.note(id))) {
                throw new ApiException(HttpStatus.CONFLICT, ApiErrorCodes.COST_ALERT_ALREADY_RESOLVED,
                        "预警已处理，请查看最新处置记录");
            }
        }
        return detail(id);
    }

    // 统一处理预警编号不存在的情况。
    private CostAlertVO requireAlert(String id) {
        var alert = mapper.find(id);
        if (alert == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, ApiErrorCodes.COST_ALERT_NOT_FOUND, "预警不存在");
        }
        return alert;
    }
}
