package com.quotax.server.cost;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.quotax.common.CostBudgetConstants.Dimension;
import com.quotax.common.ModelCostConstants;
import com.quotax.pojo.entity.BudgetEstimateEntity;
import com.quotax.pojo.entity.CostAlertSourceEntity;
import com.quotax.pojo.entity.CostGroupEntity;
import com.quotax.pojo.entity.CostMetricsEntity;
import com.quotax.pojo.vo.CostAnalysisVO;
import com.quotax.pojo.vo.CostMetricsVO;
import com.quotax.pojo.vo.CostShareVO;
import com.quotax.pojo.vo.CostTrendVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CostAnalysisService {
    private static final CostMetricsVO EMPTY = new CostMetricsVO(0, 0, 0, 0, null, "0", "0", "0", "0", "0", null);
    private final CostAnalysisMapper mapper;

    // 注入分析查询接口，所有指标均来自历史调用与成本快照。
    CostAnalysisService(CostAnalysisMapper mapper) {
        this.mapper = mapper;
    }

    // 单日及区间预算报表共用范围内的日统计，排除跨日合计行。
    @Transactional(readOnly = true)
    public List<CostMetricsEntity> budgetMetrics(LocalDate start, LocalDate end, String appId) {
        return mapper.daily(ModelCostService.costQuery(start, end, appId, null, 0)).stream()
                .filter(row -> row.day() != null).toList();
    }

    // 一次获取所有日估算，排除跨天总计，避免按应用重复扫描调用记录。
    @Transactional(readOnly = true)
    public List<BudgetEstimateEntity> budgetEstimates(LocalDate start, LocalDate end, boolean applications) {
        return mapper.budgetEstimates(ModelCostService.costQuery(start, end, null, null, 0), applications).stream()
                .filter(row -> row.day() != null).toList();
    }

    // 首次越线时在同一事务快照中保存对应范围的应用与模型构成。
    @Transactional(readOnly = true)
    public List<CostAlertSourceEntity> alertSources(LocalDate day, String appId) {
        var query = ModelCostService.costQuery(day, day, appId, null, 0);
        var sources = new ArrayList<CostAlertSourceEntity>();
        addSources(sources, Dimension.APPLICATION, mapper.applications(query, ModelCostConstants.APPLICATION_RANK_LIMIT));
        addSources(sources, Dimension.MODEL, mapper.models(query));
        return sources;
    }

    // 分维度保留同额时的稳定排序及未舍入金额。
    private static void addSources(List<CostAlertSourceEntity> sources, Dimension dimension, List<CostGroupEntity> rows) {
        int rank = 0;
        for (var row : rows) {
            sources.add(new CostAlertSourceEntity(dimension, ++rank, row.key(), row.displayName(),
                    row.estimated(), row.estimatedCny()));
        }
    }

    // 使用同一只读事务查询区间合计、每日趋势、应用排行和模型占比。
    @Transactional(readOnly = true)
    public CostAnalysisVO analyze(LocalDate startDate, LocalDate endDate, String appId, String modelName) {
        var query = ModelCostService.costQuery(startDate, endDate, appId, modelName, 0);
        Map<LocalDate, CostMetricsVO> days = new HashMap<>();
        CostMetricsVO summary = EMPTY;
        BigDecimal amount = null;
        for (CostMetricsEntity row : mapper.daily(query)) {
            if (row.day() == null) {
                summary = metrics(row);
                amount = row.estimatedCny();
            } else {
                days.put(row.day(), metrics(row));
            }
        }
        var trend = startDate.datesUntil(endDate.plusDays(1))
                .map(day -> new CostTrendVO(day, days.getOrDefault(day, EMPTY))).toList();
        if (amount == null) {
            return new CostAnalysisVO(summary, trend, List.of(), List.of());
        }
        return new CostAnalysisVO(summary, trend,
                shares(mapper.applications(query, ModelCostConstants.APPLICATION_RANK_LIMIT), amount),
                shares(mapper.models(query), amount));
    }

    // 依据真实 Token 总数计算命中率，区分零成本与没有可估算记录。
    private static CostMetricsVO metrics(CostMetricsEntity row) {
        return new CostMetricsVO(row.total(), row.estimated(), row.missing(), row.pending(),
                row.estimatedCny() == null ? null : row.estimatedCny().toPlainString(),
                count(row.chargedPoints()), count(row.inputTokens()), count(row.outputTokens()),
                count(row.cacheHitTokens()), count(row.cacheInputTokens()),
                percent(row.cacheHitTokens(), row.cacheInputTokens()));
    }

    // 没有可累加的点数或 Token 时返回零，并保留大整数精度。
    private static String count(BigDecimal value) {
        return value == null ? "0" : value.toPlainString();
    }

    // 使用全量金额作为分母，应用排行截断不影响占比。
    private static List<CostShareVO> shares(List<CostGroupEntity> rows, BigDecimal total) {
        return rows.stream().map(row -> new CostShareVO(row.key(), row.estimated(),
                row.estimatedCny().toPlainString(), percent(row.estimatedCny(), total))).toList();
    }

    // 百分数保留两位小数，无有效分母时不推断为零。
    private static String percent(BigDecimal part, BigDecimal total) {
        return total == null || total.signum() == 0 ? null
                : part.movePointRight(2).divide(total, 2, RoundingMode.HALF_UP).toPlainString();
    }
}
