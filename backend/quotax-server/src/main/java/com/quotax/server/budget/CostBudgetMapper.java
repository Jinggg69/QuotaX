package com.quotax.server.budget;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.quotax.pojo.entity.CostAlertEntity;
import com.quotax.pojo.entity.CostAlertThresholdEntity;
import com.quotax.pojo.entity.CostBudgetEntity;
import com.quotax.pojo.vo.CostAlertVO;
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

    // 查询全部或仅未读的预警数量。
    @Select("""
            <script>SELECT COUNT(*) FROM cost_alert
            <if test="unreadOnly">WHERE acknowledged_at IS NULL</if></script>
            """)
    long count(@Param("unreadOnly") boolean unreadOnly);

    // 按触发时间稳定分页，金额使用十进制字符串返回。
    @Select("""
            <script>
            SELECT a.id, a.cost_day, a.budget_version, a.basis, a.alert_level, a.threshold_percent,
                   CAST(b.daily_cny AS CHAR), CAST(a.amount AS CHAR), a.bill_version,
                   a.triggered_at, a.acknowledged_by, a.acknowledged_at
            FROM cost_alert a JOIN cost_budget b ON a.budget_version = b.version
            <if test="unreadOnly">WHERE a.acknowledged_at IS NULL</if>
            ORDER BY a.triggered_at DESC, a.id DESC LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<CostAlertVO> alerts(@Param("unreadOnly") boolean unreadOnly,
                             @Param("limit") int limit, @Param("offset") long offset);

    // 只记录首次确认，重复操作不覆盖原处理人。
    @Update("""
            UPDATE cost_alert SET acknowledged_by = #{operator}, acknowledged_at = #{at}
            WHERE id = #{id} AND acknowledged_at IS NULL
            """)
    int acknowledge(@Param("id") String id, @Param("operator") String operator, @Param("at") Instant at);

    // 区分重复确认和不存在的预警。
    @Select("SELECT EXISTS(SELECT 1 FROM cost_alert WHERE id = #{id})")
    boolean exists(String id);
}
