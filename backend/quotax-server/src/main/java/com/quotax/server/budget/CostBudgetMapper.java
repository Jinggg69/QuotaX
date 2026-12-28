package com.quotax.server.budget;

import java.time.LocalDate;
import java.util.List;

import com.quotax.pojo.entity.CostAlertEntity;
import com.quotax.pojo.entity.CostAlertSourceEntity;
import com.quotax.pojo.entity.CostAlertThresholdEntity;
import com.quotax.pojo.entity.CostBudgetEntity;
import org.apache.ibatis.annotations.*;

@Mapper
interface CostBudgetMapper {
    String POLICIES = """
            SELECT version, effective_day, daily_cny, warning_percent, enabled, operator_name, updated_at
            FROM cost_budget
            """;

    // 预算配置和预警任务共用独立的行锁，不占用共享额度账户锁。
    @Select("SELECT version FROM cost_budget WHERE version = 0 FOR UPDATE")
    int lock();

    // 查找该上海自然日最后生效的预算。
    @Select(POLICIES + " WHERE effective_day <= #{day} ORDER BY effective_day DESC, version DESC LIMIT 1")
    CostBudgetEntity policy(LocalDate day);

    // 以版本上界向前翻查真实设置记录，排除内部锁行。
    @Select(POLICIES + " WHERE version BETWEEN 1 AND #{through} ORDER BY version DESC LIMIT #{limit}")
    List<CostBudgetEntity> history(@Param("through") int through, @Param("limit") int limit);

    // 批量读取检查区间内的每日最终版本及区间开始时有效的版本。
    @Select(POLICIES + """
            WHERE version IN (
                SELECT MAX(version) FROM cost_budget WHERE effective_day BETWEEN #{start} AND #{end}
                GROUP BY effective_day
            ) OR version = (SELECT MAX(version) FROM cost_budget WHERE effective_day < #{start})
            ORDER BY version DESC
            """)
    List<CostBudgetEntity> policies(@Param("start") LocalDate start, @Param("end") LocalDate end);

    // 追加不可变的配置版本，历史预警继续引用原上限。
    @Insert("""
            INSERT INTO cost_budget (version, effective_day, daily_cny, warning_percent, enabled, operator_name, updated_at)
            VALUES (#{version}, #{effectiveDay}, #{dailyCny}, #{warningPercent}, #{enabled}, #{operatorName}, #{updatedAt})
            """)
    void save(CostBudgetEntity policy);

    // 一次读取区间内的最高已触发比例，已读状态不影响去重。
    @Select("""
            SELECT cost_day, budget_version, basis, MAX(threshold_percent) FROM cost_alert
            WHERE cost_day BETWEEN #{start} AND #{end}
            GROUP BY cost_day, budget_version, basis
            """)
    List<CostAlertThresholdEntity> thresholds(@Param("start") LocalDate start, @Param("end") LocalDate end);

    // 仅记录首次越线的金额与当时使用的供应商账单版本。
    @Insert("""
            INSERT INTO cost_alert (id, cost_day, budget_version, basis, alert_level, threshold_percent,
                amount, bill_version, triggered_at)
            VALUES (#{id}, #{costDay}, #{budgetVersion}, #{basis}, #{level}, #{thresholdPercent},
                #{amount}, #{billVersion}, #{triggeredAt})
            """)
    void alert(CostAlertEntity alert);

    // 批量保存首次越线时的费用构成，已确认费用使用供应商历史账单。
    @Insert("""
            <script>
            INSERT INTO cost_alert_source (alert_id, dimension, rank_no, group_key, display_name, calls, amount)
            VALUES <foreach collection="rows" item="row" separator=",">
                (#{id}, #{row.dimension}, #{row.rank}, #{row.key}, #{row.displayName}, #{row.calls}, #{row.amount})
            </foreach>
            </script>
            """)
    void addSources(@Param("id") String id, @Param("rows") List<CostAlertSourceEntity> rows);
}
