package com.quotax.server.cost;

import java.util.List;

import com.quotax.pojo.dto.CostQueryDTO;
import com.quotax.pojo.entity.BudgetEstimateEntity;
import com.quotax.pojo.entity.CostGroupEntity;
import com.quotax.pojo.entity.CostMetricsEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
interface CostAnalysisMapper {
    String VALID_CACHE = """
            g.status = 'SETTLED' AND g.input_tokens &gt; 0
            AND c.cache_hit &gt;= 0 AND c.cache_miss &gt;= 0
            AND CAST(c.cache_hit AS DECIMAL(20)) + c.cache_miss = g.input_tokens
            """;
    String GROUP_COST = """
            , COUNT(*) AS estimated, SUM(c.amount) AS estimated_cny
            """ + ModelCostMapper.FILTERED_CALLS + """
            AND g.status = 'SETTLED' AND c.amount IS NOT NULL
            """;

    // UTC 会话按上海调用日分组，汇总行日期为空，缓存比率只统计拆分可信的输入。
    @Select("<script>" + """
            SELECT DATE(CONVERT_TZ(g.created_at, '+00:00', '+08:00')) AS call_day,
            """ + ModelCostMapper.COUNTS + """
                   SUM(CASE WHEN g.status = 'SETTLED' THEN c.amount END) AS estimated_cny,
                   SUM(CASE WHEN g.status = 'SETTLED' THEN g.charged_points END) AS charged_points,
                   SUM(CASE WHEN g.status = 'SETTLED' THEN g.input_tokens END) AS input_tokens,
                   SUM(CASE WHEN g.status = 'SETTLED' THEN g.output_tokens END) AS output_tokens,
            """ + " SUM(CASE WHEN " + VALID_CACHE + " THEN c.cache_hit END) AS cache_hit_tokens,"
              + " SUM(CASE WHEN " + VALID_CACHE + " THEN g.input_tokens END) AS cache_input_tokens "
              + ModelCostMapper.FILTERED_CALLS + " GROUP BY call_day WITH ROLLUP</script>")
    List<CostMetricsEntity> daily(@Param("q") CostQueryDTO query);

    // 自动检查只汇总有依据的真实结算费用，启用应用预算时同时生成应用行和每日合计行。
    @Select("<script>" + """
            SELECT DATE(CONVERT_TZ(g.created_at, '+00:00', '+08:00')) AS call_day,
                   <choose><when test="applications">g.app_id</when><otherwise>NULL</otherwise></choose> AS app_id,
                   SUM(c.amount)
            """ + ModelCostMapper.FILTERED_CALLS + """
            AND g.status = 'SETTLED' AND c.amount IS NOT NULL
            GROUP BY call_day <if test="applications">, g.app_id WITH ROLLUP</if>
            </script>
            """)
    List<BudgetEstimateEntity> budgetEstimates(@Param("q") CostQueryDTO query, @Param("applications") boolean applications);

    // 先截取应用榜单再关联名称，确保预警留存触发时的名称。
    @Select("<script>SELECT top_apps.app_id, a.name, top_apps.estimated, top_apps.estimated_cny"
            + " FROM (SELECT g.app_id" + GROUP_COST
            + " GROUP BY g.app_id ORDER BY estimated_cny DESC, g.app_id LIMIT #{limit}) top_apps"
            + " JOIN application a ON a.id = top_apps.app_id"
            + " ORDER BY top_apps.estimated_cny DESC, top_apps.app_id</script>")
    List<CostGroupEntity> applications(@Param("q") CostQueryDTO query, @Param("limit") int limit);

    // 按请求模型聚合已结算费用，使用原始模型名作为展示名称。
    @Select("<script>SELECT g.model_name, g.model_name AS display_name" + GROUP_COST
            + " GROUP BY g.model_name ORDER BY estimated_cny DESC, g.model_name</script>")
    List<CostGroupEntity> models(@Param("q") CostQueryDTO query);
}
