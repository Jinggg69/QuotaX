package com.quotax.server.budget;

import java.time.Instant;
import java.util.List;

import com.quotax.pojo.entity.CostAlertSourceEntity;
import com.quotax.pojo.vo.CostAlertVO;
import org.apache.ibatis.annotations.*;

@Mapper
interface CostAlertMapper {
    String ALERT = """
            SELECT a.id, a.cost_day, a.budget_version, a.basis, a.alert_level, a.threshold_percent,
                   CAST(b.daily_cny AS CHAR), CAST(a.amount AS CHAR), a.bill_version,
                   a.triggered_at, a.acknowledged_by, a.acknowledged_at, a.resolved_by, a.resolved_at,
                   b.app_id, src.display_name
            FROM cost_alert a JOIN cost_budget b ON a.budget_version = b.version
            LEFT JOIN cost_alert_source src ON src.alert_id = a.id AND src.dimension = 'APPLICATION'
                AND src.rank_no = 1 AND b.app_id IS NOT NULL
            """;
    String FILTER = """
            <where>
                <if test="appId != null">AND b.app_id = #{appId}</if>
                <if test="unreadOnly">AND a.acknowledged_at IS NULL</if>
                <if test="unresolvedOnly">AND a.resolved_at IS NULL</if>
            </where>
            """;

    // 仅按应用筛选时关联预算表，导航未读数仍走原索引。
    @Select("<script>SELECT COUNT(*) FROM cost_alert a "
            + "<if test='appId != null'>JOIN cost_budget b ON a.budget_version = b.version</if> "
            + FILTER + "</script>")
    long count(@Param("unreadOnly") boolean unreadOnly, @Param("unresolvedOnly") boolean unresolvedOnly,
               @Param("appId") String appId);

    // 按应用筛选并按触发时间稳定分页，处置正文只在详情接口返回。
    @Select("<script>" + ALERT + FILTER + """
            ORDER BY a.triggered_at DESC, a.id DESC LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<CostAlertVO> alerts(@Param("unreadOnly") boolean unreadOnly, @Param("unresolvedOnly") boolean unresolvedOnly,
                             @Param("limit") int limit, @Param("offset") long offset, @Param("appId") String appId);

    // 通过触发时记录的预算版本查询预警原始依据。
    @Select(ALERT + " WHERE a.id = #{id}")
    CostAlertVO find(String id);

    // 按照触发时的分组顺序返回来源明细。
    @Select("""
            SELECT dimension, rank_no, group_key, display_name, calls, amount
            FROM cost_alert_source WHERE alert_id = #{id} ORDER BY dimension, rank_no
            """)
    List<CostAlertSourceEntity> sources(String id);

    // 获取处置说明，未处理时为空。
    @Select("SELECT resolution_note FROM cost_alert WHERE id = #{id}")
    String note(String id);

    // 只记录首次阅读，重复操作不覆盖原阅读人。
    @Update("""
            UPDATE cost_alert SET acknowledged_by = #{operator}, acknowledged_at = #{at}
            WHERE id = #{id} AND acknowledged_at IS NULL
            """)
    int acknowledge(@Param("id") String id, @Param("operator") String operator, @Param("at") Instant at);

    // 原子关闭待处理预警，直接处置也标记已读，保留已有首次阅读人。
    @Update("""
            UPDATE cost_alert
            SET acknowledged_by = COALESCE(acknowledged_by, #{operator}),
                acknowledged_at = COALESCE(acknowledged_at, #{at}),
                resolved_by = #{operator}, resolved_at = #{at}, resolution_note = #{note}
            WHERE id = #{id} AND resolved_at IS NULL
            """)
    int resolve(@Param("id") String id, @Param("operator") String operator, @Param("at") Instant at,
                @Param("note") String note);
}
