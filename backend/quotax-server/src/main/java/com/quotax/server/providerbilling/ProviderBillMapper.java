package com.quotax.server.providerbilling;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.quotax.pojo.entity.ProviderBillEntity;
import com.quotax.pojo.entity.ProviderBillLineEntity;
import com.quotax.pojo.entity.ProviderUsageEntity;
import org.apache.ibatis.annotations.*;

@Mapper
interface ProviderBillMapper {
    String COLUMNS = """
            SELECT l.bill_day, l.model_name, l.billed_cny, l.billed_input, l.billed_output,
                   l.settled, l.pending, l.incomplete, l.estimated_cny, l.local_input, l.local_output,
                   l.reviewed_by, l.reason, l.reviewed_at
            FROM provider_bill_line l
            """;

    // 唯一日键同时处理首次并发导入，并持有行锁直至事务提交。
    @Insert("""
            INSERT INTO provider_bill_day (bill_day) VALUES (#{day})
            ON DUPLICATE KEY UPDATE bill_day = provider_bill_day.bill_day
            """)
    void lockDay(LocalDate day);

    // 读取当前版本，零表示刚创建日键。
    @Select("SELECT current_version FROM provider_bill_day WHERE bill_day = #{day}")
    Integer current(LocalDate day);

    // 按上海调用日和模型一次汇总整段用量，使用业务时区偏移兼容历史夏令时，不依赖 MySQL 时区表。
    @Select("""
            SELECT DATE(TIMESTAMPADD(SECOND, IF(g.created_at < #{changeAt}, #{beforeSeconds}, #{afterSeconds}),
                       g.created_at)) AS bill_day,
                   COALESCE(NULLIF(g.model_name, ''), 'unknown') AS model_key,
                   SUM(g.status = 'SETTLED'), SUM(g.status <> 'SETTLED'),
                   SUM(g.status = 'SETTLED' AND
                       (c.amount IS NULL OR g.input_tokens IS NULL OR g.output_tokens IS NULL)),
                   CASE WHEN COUNT(CASE WHEN g.status = 'SETTLED' THEN c.amount END) = COUNT(*)
                        THEN SUM(c.amount) END,
                   CASE WHEN COUNT(CASE WHEN g.status = 'SETTLED' THEN g.input_tokens END) = COUNT(*)
                        THEN SUM(g.input_tokens) END,
                   CASE WHEN COUNT(CASE WHEN g.status = 'SETTLED' THEN g.output_tokens END) = COUNT(*)
                        THEN SUM(g.output_tokens) END
            FROM gateway_call g LEFT JOIN model_cost c ON c.request_id = g.request_id
            WHERE g.provider_type = 'deepseek' AND g.status <> 'RELEASED'
              AND g.created_at >= #{start} AND g.created_at < #{end}
            GROUP BY bill_day, model_key
            """)
    List<ProviderUsageEntity> usage(@Param("start") Instant start, @Param("end") Instant end,
                                    @Param("changeAt") Instant changeAt, @Param("beforeSeconds") int beforeSeconds,
                                    @Param("afterSeconds") int afterSeconds);

    // 保存每次导入、更正或重新核对的操作人和时间。
    @Insert("""
            INSERT INTO provider_bill (bill_day, version, operation, operator_name, created_at)
            VALUES (#{billDay}, #{version}, #{operation}, #{operatorName}, #{createdAt})
            """)
    void insert(ProviderBillEntity bill);

    // 同一版本一次写入双方数据及仍然有效的复核记录。
    @Insert("""
            <script>
            INSERT INTO provider_bill_line (bill_day, version, model_name, billed_cny, billed_input,
                billed_output, settled, pending, incomplete, estimated_cny, local_input, local_output,
                reviewed_by, reason, reviewed_at) VALUES
            <foreach collection="lines" item="l" separator=",">
            (#{bill.billDay}, #{bill.version}, #{l.modelName}, #{l.billedCny}, #{l.billedInput},
             #{l.billedOutput}, #{l.settled}, #{l.pending}, #{l.incomplete}, #{l.estimatedCny},
             #{l.localInput}, #{l.localOutput}, #{l.reviewedBy}, #{l.reason}, #{l.reviewedAt})
            </foreach>
            </script>
            """)
    void insertLines(@Param("bill") ProviderBillEntity bill, @Param("lines") List<ProviderBillLineEntity> lines);

    // 明细保存完成后切换日版本。
    @Update("UPDATE provider_bill_day SET current_version = #{version} WHERE bill_day = #{billDay}")
    void publish(ProviderBillEntity bill);

    // 按指定版本读取账单元数据。
    @Select("""
            SELECT bill_day, version, operation, operator_name, created_at FROM provider_bill
            WHERE bill_day = #{day} AND version = #{version}
            """)
    ProviderBillEntity find(@Param("day") LocalDate day, @Param("version") int version);

    // 按模型读取同一版本的完整对账证据。
    @Select(COLUMNS + " WHERE l.bill_day = #{day} AND l.version = #{version} ORDER BY l.model_name")
    List<ProviderBillLineEntity> lines(@Param("day") LocalDate day, @Param("version") int version);

    // 按日期倒序查询区间内已导入的当前版本，包含无明细的日期。
    @Select("""
            SELECT b.bill_day, b.version, b.operation, b.operator_name, b.created_at
            FROM provider_bill b JOIN provider_bill_day d
              ON b.bill_day = d.bill_day AND b.version = d.current_version
            WHERE d.bill_day BETWEEN #{start} AND #{end} ORDER BY d.bill_day DESC
            """)
    List<ProviderBillEntity> bills(@Param("start") LocalDate start, @Param("end") LocalDate end);

    // 一次读取当前版本明细，避免逐日访问数据库。
    @Select(COLUMNS + """
            JOIN provider_bill_day d ON l.bill_day = d.bill_day AND l.version = d.current_version
            WHERE d.bill_day BETWEEN #{start} AND #{end}
            """)
    List<ProviderBillLineEntity> currentLines(@Param("start") LocalDate start, @Param("end") LocalDate end);

    // 仅写入尚未处理的差异，复核人从运营会话获取。
    @Update("""
            UPDATE provider_bill_line SET reviewed_by = #{operator}, reason = #{reason}, reviewed_at = #{at}
            WHERE bill_day = #{day} AND version = #{version} AND model_name = #{model} AND reviewed_by IS NULL
            """)
    int review(@Param("day") LocalDate day, @Param("version") int version, @Param("model") String model,
               @Param("operator") String operator, @Param("reason") String reason, @Param("at") Instant at);
}
