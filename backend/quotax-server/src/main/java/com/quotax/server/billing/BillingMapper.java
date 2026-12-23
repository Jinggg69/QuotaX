package com.quotax.server.billing;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.quotax.pojo.dto.AppDayTotalDTO;
import com.quotax.pojo.entity.DailyStatementEntity;
import com.quotax.pojo.entity.SpendingEntity;
import com.quotax.pojo.entity.StatementLineEntity;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface BillingMapper {
    String STATEMENT_COLUMNS = """
            book_day AS bookDay, status, line_count AS lineCount, charged_points AS chargedPoints,
            generated_at AS generatedAt, published_at AS publishedAt
            """;

    String LINE_COLUMNS = """
            ledger_id AS ledgerId, book_day AS bookDay, app_id AS appId, request_id AS requestId,
            provider_receipt_id AS providerReceiptId, route_code AS routeCode,
            input_tokens AS inputTokens, output_tokens AS outputTokens, charged_points AS chargedPoints,
            called_at AS calledAt, booked_at AS bookedAt
            """;

    String SETTLED_LINES_SELECT = """
            SELECT l.id, l.book_day, l.app_id, l.reference_id, r.id, c.route_code,
                   c.input_tokens, c.output_tokens, l.charged_points, c.created_at, l.booked_at
            FROM quota_ledger l
            JOIN gateway_call c ON c.request_id = l.reference_id
            LEFT JOIN provider_receipt r ON r.request_id = c.request_id
            WHERE l.account_id = #{accountId} AND l.action = #{settleAction} AND l.book_day = #{bookDay}
            """;

    // 统计上海当天发起的全部调用，不受用量列表行数限制。
    @Select("SELECT COUNT(*) FROM gateway_call WHERE created_at >= #{start} AND created_at < #{end}")
    long countCalls(@Param("start") Instant start, @Param("end") Instant end);

    // 统计所有日期仍待核验的调用。
    @Select("SELECT COUNT(*) FROM gateway_call WHERE status = #{status}")
    long countByStatus(@Param("status") String status);

    // 仅按结算流水汇总各应用每天实扣点数，未出账日也可查看。
    @Select("""
            SELECT book_day AS bookDay, app_id AS appId, SUM(charged_points) AS chargedPoints
            FROM quota_ledger
            WHERE account_id = #{accountId} AND action = #{action} AND book_day BETWEEN #{start} AND #{end}
            GROUP BY book_day, app_id
            ORDER BY book_day, app_id
            """)
    List<SpendingEntity> spending(@Param("accountId") int accountId, @Param("action") String action,
                                  @Param("start") LocalDate start, @Param("end") LocalDate end);

    // 实时汇总指定入账日的结算流水并关联调用与回执，生成账单明细口径的数据。
    @Select("""
            SELECT l.id AS ledgerId, l.book_day AS bookDay, l.app_id AS appId, l.reference_id AS requestId,
                   r.id AS providerReceiptId, c.route_code AS routeCode,
                   c.input_tokens AS inputTokens, c.output_tokens AS outputTokens,
                   l.charged_points AS chargedPoints, c.created_at AS calledAt, l.booked_at AS bookedAt
            FROM quota_ledger l
            JOIN gateway_call c ON c.request_id = l.reference_id
            LEFT JOIN provider_receipt r ON r.request_id = c.request_id
            WHERE l.account_id = #{accountId} AND l.action = #{settleAction} AND l.book_day = #{bookDay}
            ORDER BY l.booked_at ASC, l.id ASC
            """)
    List<StatementLineEntity> findLiveLines(@Param("accountId") int accountId,
                                            @Param("settleAction") String settleAction,
                                            @Param("bookDay") LocalDate bookDay);

    // 汇总指定入账日全部结算流水的实扣点数，用于出账后的合计校验。
    @Select("""
            SELECT COALESCE(SUM(charged_points), 0)
            FROM quota_ledger
            WHERE account_id = #{accountId} AND action = #{settleAction} AND book_day = #{bookDay}
            """)
    long sumSettledPoints(@Param("accountId") int accountId,
                          @Param("settleAction") String settleAction,
                          @Param("bookDay") LocalDate bookDay);

    // 读取指定入账日的账单头。
    @Select("SELECT " + STATEMENT_COLUMNS + " FROM daily_statement WHERE book_day = #{bookDay}")
    DailyStatementEntity findStatement(@Param("bookDay") LocalDate bookDay);

    // 在事务内锁定并读取指定入账日的账单头。
    @Select("SELECT " + STATEMENT_COLUMNS + " FROM daily_statement WHERE book_day = #{bookDay} FOR UPDATE")
    DailyStatementEntity findStatementForUpdate(@Param("bookDay") LocalDate bookDay);

    // 清空指定入账日的草稿账单明细，供重建草稿使用。
    @Delete("DELETE FROM statement_line WHERE book_day = #{bookDay}")
    void deleteLinesByBookDay(@Param("bookDay") LocalDate bookDay);

    // 更新账单的生成时间，供重建草稿后刷新快照时间戳。
    @Update("UPDATE daily_statement SET generated_at = #{generatedAt} WHERE book_day = #{bookDay}")
    void updateGeneratedAt(@Param("bookDay") LocalDate bookDay, @Param("generatedAt") Instant generatedAt);

    // 按入账日倒序读取最近的账单头。
    @Select("SELECT " + STATEMENT_COLUMNS + " FROM daily_statement ORDER BY book_day DESC LIMIT #{limit}")
    List<DailyStatementEntity> findRecentStatements(@Param("limit") int limit);

    // 插入草稿账单头，入账日主键冲突时由调用方复用已有账单。
    @Insert("""
            INSERT INTO daily_statement (book_day, status, line_count, charged_points, generated_at, published_at)
            VALUES (#{bookDay}, #{status}, #{lineCount}, #{chargedPoints}, #{generatedAt},
                    #{publishedAt,jdbcType=TIMESTAMP})
            """)
    void insertStatement(DailyStatementEntity statement);

    // 将指定入账日的结算流水连同调用与回执关联信息直接写入账单明细快照。
    @Insert("""
            INSERT INTO statement_line (
                ledger_id, book_day, app_id, request_id, provider_receipt_id, route_code,
                input_tokens, output_tokens, charged_points, called_at, booked_at
            )
            """ + SETTLED_LINES_SELECT)
    int insertLinesFromLedger(@Param("accountId") int accountId,
                              @Param("settleAction") String settleAction,
                              @Param("bookDay") LocalDate bookDay);

    // 回填账单头的明细条数与实扣合计。
    @Update("""
            UPDATE daily_statement
            SET line_count = (SELECT COUNT(*) FROM statement_line WHERE book_day = #{bookDay}),
                charged_points = (SELECT COALESCE(SUM(charged_points), 0) FROM statement_line WHERE book_day = #{bookDay})
            WHERE book_day = #{bookDay}
            """)
    void refreshTotals(@Param("bookDay") LocalDate bookDay);

    // 将草稿账单条件更新为已发布，返回影响行数。
    @Update("""
            UPDATE daily_statement
            SET status = #{publishedStatus}, published_at = #{publishedAt}
            WHERE book_day = #{bookDay} AND status = #{draftStatus}
            """)
    int publish(@Param("bookDay") LocalDate bookDay,
                @Param("draftStatus") String draftStatus,
                @Param("publishedStatus") String publishedStatus,
                @Param("publishedAt") Instant publishedAt);

    // 按入账时间顺序读取指定入账日的账单明细快照。
    @Select("SELECT " + LINE_COLUMNS + """
            FROM statement_line
            WHERE book_day = #{bookDay}
            ORDER BY booked_at ASC, ledger_id ASC
            """)
    List<StatementLineEntity> findLines(@Param("bookDay") LocalDate bookDay);

    // 按入账日和应用分组汇总入账日区间内的账单明细快照。
    @Select("""
            SELECT book_day AS bookDay, app_id AS appId, COUNT(*) AS count,
                   COALESCE(SUM(input_tokens), 0) AS inputTokens,
                   COALESCE(SUM(output_tokens), 0) AS outputTokens,
                   COALESCE(SUM(charged_points), 0) AS chargedPoints
            FROM statement_line
            WHERE book_day BETWEEN #{fromDay} AND #{toDay}
            GROUP BY book_day, app_id
            ORDER BY book_day DESC, app_id ASC
            """)
    List<AppDayTotalDTO> findAppTotals(@Param("fromDay") LocalDate fromDay, @Param("toDay") LocalDate toDay);
}
