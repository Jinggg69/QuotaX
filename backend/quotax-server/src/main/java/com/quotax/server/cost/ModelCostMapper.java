package com.quotax.server.cost;

import java.time.LocalDate;
import java.util.List;

import com.quotax.pojo.dto.CostQueryDTO;
import com.quotax.pojo.dto.ModelPriceDTO;
import com.quotax.pojo.entity.ModelCostEntity;
import com.quotax.pojo.entity.ModelPriceEntity;
import com.quotax.pojo.vo.CostSummaryVO;
import com.quotax.pojo.vo.ModelCostVO;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
interface ModelCostMapper {
    String PRICES = """
            SELECT model_name, effective_date, off_hit, off_miss, off_output, peak_hit, peak_miss, peak_output, source
            FROM model_price WHERE provider_type = 'deepseek' AND currency = 'CNY'
            """;
    String DETAILS = """
            SELECT g.request_id, g.app_id, g.model_name, g.upstream_model, g.created_at, g.status,
                   CAST(g.charged_points AS CHAR), g.input_tokens, g.output_tokens,
                   c.cache_hit, c.cache_miss, c.generated_at, c.price_version, c.period_name,
                   CAST(c.hit_price AS CHAR), CAST(c.miss_price AS CHAR), CAST(c.output_price AS CHAR), c.source,
                   CAST(CASE WHEN g.status = 'SETTLED' THEN c.amount END AS CHAR) AS estimated_cny
            """;
    String CALLS = """
            FROM gateway_call g LEFT JOIN model_cost c ON c.request_id = g.request_id
            WHERE g.provider_type = 'deepseek'
            """;
    String FILTERED_CALLS = CALLS + """
            AND g.created_at &gt;= #{q.start} AND g.created_at &lt; #{q.end}
            <if test="q.appId != null">AND g.app_id = #{q.appId}</if>
            <if test="q.modelName != null">AND g.model_name = #{q.modelName}</if>
            """;

    String COUNTS = """
            COUNT(*) AS total,
            COUNT(CASE WHEN g.status = 'SETTLED' THEN c.amount END) AS estimated,
            COUNT(CASE WHEN g.status = 'SETTLED' AND c.amount IS NULL THEN 1 END) AS missing,
            COUNT(CASE WHEN g.status = 'PENDING_REVIEW' THEN 1 END) AS pending,
            """;

    // 查找计价日已生效的最近一版人民币报价。
    @Select(PRICES + " AND model_name = #{model} AND effective_date <= #{day} ORDER BY effective_date DESC LIMIT 1")
    ModelPriceEntity activePrice(@Param("model") String model, @Param("day") LocalDate day);

    // 返回所有报价，未来版本和历史版本均可追溯。
    @Select(PRICES + " ORDER BY effective_date DESC, model_name")
    List<ModelPriceEntity> prices();

    // 以模型和生效日唯一标识价格版本，不覆盖旧价。
    @Insert("""
            INSERT INTO model_price (provider_type, model_name, currency, effective_date,
                off_hit, off_miss, off_output, peak_hit, peak_miss, peak_output, source)
            VALUES ('deepseek', #{modelName}, 'CNY', #{effectiveDate},
                #{offHit}, #{offMiss}, #{offOutput}, #{peakHit}, #{peakMiss}, #{peakOutput}, #{source})
            """)
    void add(ModelPriceDTO price);

    // 首次收到回执时固化计量和单价，同一请求的重复通知不重算。
    @Insert("""
            INSERT INTO model_cost (request_id, cache_hit, cache_miss, generated_at, price_version,
                period_name, hit_price, miss_price, output_price, source, amount)
            VALUES (#{requestId}, #{cacheHit}, #{cacheMiss}, #{generatedAt}, #{priceVersion},
                #{periodName}, #{hitPrice}, #{missPrice}, #{outputPrice}, #{source}, #{amount})
            ON DUPLICATE KEY UPDATE request_id = model_cost.request_id
            """)
    void save(ModelCostEntity cost);

    // 与分析页共用状态计数，汇总当日已结算且有依据的费用。
    @Select("<script>SELECT " + COUNTS + """
                   CAST(SUM(CASE WHEN g.status = 'SETTLED' THEN c.amount END) AS CHAR) AS estimated_cny
            """ + FILTERED_CALLS + "</script>")
    CostSummaryVO summary(@Param("q") CostQueryDTO query);

    // 按调用日期稳定分页，仅返回运营核对所需字段。
    @Select("<script>" + DETAILS + FILTERED_CALLS + " ORDER BY g.created_at DESC, g.request_id DESC LIMIT #{limit} OFFSET #{q.offset}</script>")
    List<ModelCostVO> records(@Param("q") CostQueryDTO query, @Param("limit") int limit);

    // 批量补齐用量页的成本信息，避免逐笔查询。
    @Select("<script>" + DETAILS + CALLS + """
            AND g.request_id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<ModelCostVO> byIds(@Param("ids") List<String> ids);
}
