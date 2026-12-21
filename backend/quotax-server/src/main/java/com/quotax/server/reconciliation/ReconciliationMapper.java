package com.quotax.server.reconciliation;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.quotax.pojo.dto.CallLedgerCheckDTO;
import com.quotax.pojo.dto.OverCapCallDTO;
import com.quotax.pojo.dto.OverdueCallDTO;
import com.quotax.pojo.dto.ReceiptCallCheckDTO;
import com.quotax.pojo.dto.StatementAuditDTO;
import com.quotax.pojo.entity.ReconciliationActionEntity;
import com.quotax.pojo.entity.ReconciliationDiffEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface ReconciliationMapper {
    String DIFF_COLUMNS = """
            id, dedup_key AS dedupKey, rule, status, request_id AS requestId, book_day AS bookDay,
            expected_value AS expectedValue, actual_value AS actualValue, evidence_ids AS evidenceIds,
            scan_count AS scanCount, first_seen_at AS firstSeenAt, last_seen_at AS lastSeenAt,
            resolved_at AS resolvedAt, updated_at AS updatedAt
            """;

    String ACTION_COLUMNS = """
            id, diff_id AS diffId, operation_id AS operationId, action_type AS actionType,
            operator_name AS operatorName, reason, before_status AS beforeStatus, after_status AS afterStatus,
            original_calculated_points AS originalCalculatedPoints,
            approved_charged_points AS approvedChargedPoints,
            cap_diff_points AS capDiffPoints, settlement_ledger_id AS settlementLedgerId,
            created_at AS createdAt
            """;

    // 按可选状态筛选对账差异，待处理排在前面并按更新时间倒序返回。
    @Select("<script>SELECT " + DIFF_COLUMNS + """
            FROM reconciliation_diff
            <where>
                <if test="status != null">AND status = #{status}</if>
            </where>
            ORDER BY CASE WHEN status = 'OPEN' THEN 0 ELSE 1 END ASC, updated_at DESC, id DESC
            LIMIT #{limit}
            </script>
            """)
    List<ReconciliationDiffEntity> findDiffs(@Param("status") String status, @Param("limit") int limit);

    // 按差异编号查询单条对账差异记录。
    @Select("SELECT " + DIFF_COLUMNS + " FROM reconciliation_diff WHERE id = #{id}")
    ReconciliationDiffEntity findDiffById(@Param("id") String id);

    // 在事务内锁定并查询单条对账差异记录。
    @Select("SELECT " + DIFF_COLUMNS + " FROM reconciliation_diff WHERE id = #{id} FOR UPDATE")
    ReconciliationDiffEntity findDiffByIdForUpdate(@Param("id") String id);

    // 按去重键查询已有对账差异记录。
    @Select("SELECT " + DIFF_COLUMNS + " FROM reconciliation_diff WHERE dedup_key = #{dedupKey}")
    ReconciliationDiffEntity findDiffByDedupKey(@Param("dedupKey") String dedupKey);

    // 查询指定规则下全部待处理差异，用于扫描后自动消警。
    @Select("SELECT " + DIFF_COLUMNS + """
            FROM reconciliation_diff
            WHERE rule = #{rule} AND status = 'OPEN'
            """)
    List<ReconciliationDiffEntity> findOpenDiffsByRule(@Param("rule") String rule);

    // 查询指定规则与入账日下的待处理差异。
    @Select("SELECT " + DIFF_COLUMNS + """
            FROM reconciliation_diff
            WHERE rule = #{rule} AND book_day = #{bookDay} AND status = 'OPEN'
            """)
    List<ReconciliationDiffEntity> findOpenDiffsByRuleAndBookDay(@Param("rule") String rule,
                                                                 @Param("bookDay") LocalDate bookDay);

    // 统计指定入账日仍处于待处理状态的阻断差异条数。
    @Select("SELECT COUNT(*) FROM reconciliation_diff WHERE book_day = #{bookDay} AND status = 'OPEN'")
    long countOpenDiffsByBookDay(@Param("bookDay") LocalDate bookDay);

    // 写入一条新的对账差异待办。
    @Insert("""
            INSERT INTO reconciliation_diff (
                id, dedup_key, rule, status, request_id, book_day, expected_value, actual_value,
                evidence_ids, scan_count, first_seen_at, last_seen_at, resolved_at, updated_at
            ) VALUES (
                #{id}, #{dedupKey}, #{rule}, #{status}, #{requestId,jdbcType=CHAR}, #{bookDay,jdbcType=DATE},
                #{expectedValue}, #{actualValue}, #{evidenceIds}, #{scanCount},
                #{firstSeenAt}, #{lastSeenAt}, #{resolvedAt,jdbcType=TIMESTAMP}, #{updatedAt}
            )
            """)
    void insertDiff(ReconciliationDiffEntity diff);

    // 重复扫描命中同一差异时刷新期望值、实际值、证据并递增扫描次数。
    @Update("""
            UPDATE reconciliation_diff
            SET status = #{status},
                request_id = #{requestId,jdbcType=CHAR},
                book_day = #{bookDay,jdbcType=DATE},
                expected_value = #{expectedValue},
                actual_value = #{actualValue},
                evidence_ids = #{evidenceIds},
                scan_count = scan_count + 1,
                last_seen_at = #{lastSeenAt},
                resolved_at = NULL,
                updated_at = #{updatedAt}
            WHERE id = #{id}
            """)
    void refreshDiffOnScan(@Param("id") String id,
                           @Param("status") String status,
                           @Param("requestId") String requestId,
                           @Param("bookDay") LocalDate bookDay,
                           @Param("expectedValue") String expectedValue,
                           @Param("actualValue") String actualValue,
                           @Param("evidenceIds") String evidenceIds,
                           @Param("lastSeenAt") Instant lastSeenAt,
                           @Param("updatedAt") Instant updatedAt);

    // 将差异状态更新为已解决并刷新证据与解决时间。
    @Update("""
            UPDATE reconciliation_diff
            SET status = 'RESOLVED',
                evidence_ids = #{evidenceIds},
                resolved_at = #{resolvedAt},
                updated_at = #{updatedAt}
            WHERE id = #{id}
            """)
    void resolveDiff(@Param("id") String id,
                     @Param("evidenceIds") String evidenceIds,
                     @Param("resolvedAt") Instant resolvedAt,
                     @Param("updatedAt") Instant updatedAt);

    // 按差异编号与操作号查询已执行的运营处理审计记录，用于幂等校验。
    @Select("SELECT " + ACTION_COLUMNS + """
            FROM reconciliation_action
            WHERE diff_id = #{diffId} AND operation_id = #{operationId}
            """)
    ReconciliationActionEntity findActionByOperationId(@Param("diffId") String diffId,
                                                       @Param("operationId") String operationId);

    // 写入运营处理差异的审计记录。
    @Insert("""
            INSERT INTO reconciliation_action (
                id, diff_id, operation_id, action_type, operator_name, reason,
                before_status, after_status, original_calculated_points,
                approved_charged_points, cap_diff_points, settlement_ledger_id, created_at
            ) VALUES (
                #{id}, #{diffId}, #{operationId}, #{actionType}, #{operatorName}, #{reason},
                #{beforeStatus}, #{afterStatus}, #{originalCalculatedPoints,jdbcType=BIGINT},
                #{approvedChargedPoints,jdbcType=BIGINT}, #{capDiffPoints,jdbcType=BIGINT},
                #{settlementLedgerId,jdbcType=CHAR}, #{createdAt}
            )
            """)
    void insertAction(ReconciliationActionEntity action);

    // 扫描实算费用超出预占额度的待核验调用（AC-12）。
    @Select("""
            SELECT c.request_id AS requestId,
                   r.id AS providerReceiptId,
                   c.reserve_ledger_id AS reserveLedgerId,
                   c.reserved_points AS reservedPoints,
                   c.calculated_points AS calculatedPoints
            FROM gateway_call c
            LEFT JOIN provider_receipt r ON r.request_id = c.request_id
            WHERE c.status = 'PENDING_REVIEW'
              AND c.calculated_points IS NOT NULL
              AND c.calculated_points > c.reserved_points
            ORDER BY c.created_at ASC, c.request_id ASC
            """)
    List<OverCapCallDTO> findOverCapCalls();

    // 扫描超过 24 小时仍未终态或已停止自动轮询的待核验调用（排除超预占调用）。
    @Select("""
            SELECT c.request_id AS requestId,
                   c.provider_request_id AS providerRequestId,
                   c.reserve_ledger_id AS reserveLedgerId,
                   c.status AS status,
                   c.provider_type AS providerType,
                   c.upstream_response_id AS upstreamResponseId
            FROM gateway_call c
            WHERE c.status = 'PENDING_REVIEW'
              AND NOT (c.calculated_points IS NOT NULL AND c.calculated_points > c.reserved_points)
              AND (c.created_at <= #{overdueBefore} OR c.next_check_at IS NULL)
            ORDER BY c.created_at ASC, c.request_id ASC
            """)
    List<OverdueCallDTO> findOverduePendingCalls(@Param("overdueBefore") Instant overdueBefore);

    // 扫描上游回执结果与调用终态相互矛盾的记录。
    @Select("""
            SELECT c.request_id AS requestId,
                   r.id AS receiptId,
                   r.outcome AS receiptOutcome,
                   c.status AS callStatus,
                   sl.book_day AS bookDay
            FROM provider_receipt r
            JOIN gateway_call c ON c.request_id = r.request_id
            LEFT JOIN quota_ledger sl
              ON sl.account_id = #{accountId}
             AND sl.action = #{settleAction}
             AND sl.reference_id = c.request_id
            WHERE (r.outcome = 'SUCCESS' AND c.status = 'RELEASED')
               OR (r.outcome = 'FREE_FAILURE' AND c.status = 'SETTLED')
            ORDER BY c.created_at ASC, c.request_id ASC
            """)
    List<ReceiptCallCheckDTO> findReceiptCallMismatches(@Param("accountId") int accountId,
                                                        @Param("settleAction") String settleAction);

    // 扫描调用记录与结算/释放流水缺失、金额不一致或重复终态的异常。
    @Select("""
            SELECT c.request_id AS requestId,
                   c.status AS callStatus,
                   c.reserved_points AS reservedPoints,
                   c.charged_points AS callChargedPoints,
                   c.calculated_points AS callCalculatedPoints,
                   sl.id AS settleLedgerId,
                   sl.charged_points AS settleChargedPoints,
                   sl.book_day AS settleBookDay,
                   rl.id AS releaseLedgerId,
                   r.id AS receiptId,
                   r.outcome AS receiptOutcome
            FROM gateway_call c
            LEFT JOIN quota_ledger sl
              ON sl.account_id = #{accountId} AND sl.action = #{settleAction} AND sl.reference_id = c.request_id
            LEFT JOIN quota_ledger rl
              ON rl.account_id = #{accountId} AND rl.action = #{releaseAction} AND rl.reference_id = c.request_id
            LEFT JOIN provider_receipt r
              ON r.request_id = c.request_id
            WHERE (c.status = 'SETTLED' AND sl.id IS NULL)
               OR (sl.id IS NOT NULL AND c.status <> 'SETTLED')
               OR (sl.id IS NOT NULL AND rl.id IS NOT NULL)
               OR (c.status = 'SETTLED' AND sl.id IS NOT NULL
                   AND (c.charged_points IS NULL OR c.charged_points <> sl.charged_points))
               OR (c.status = 'SETTLED' AND c.calculated_points IS NOT NULL
                   AND c.calculated_points <= c.reserved_points
                   AND (c.charged_points IS NULL OR c.charged_points <> c.calculated_points))
            ORDER BY c.created_at ASC, c.request_id ASC
            """)
    List<CallLedgerCheckDTO> findCallLedgerMismatches(@Param("accountId") int accountId,
                                                      @Param("settleAction") String settleAction,
                                                      @Param("releaseAction") String releaseAction);

    // 扫描存在结算流水但缺失对应调用记录的孤立流水。
    @Select("""
            SELECT l.reference_id AS requestId,
                   'MISSING_CALL' AS callStatus,
                   0 AS reservedPoints,
                   NULL AS callChargedPoints,
                   NULL AS callCalculatedPoints,
                   l.id AS settleLedgerId,
                   l.charged_points AS settleChargedPoints,
                   l.book_day AS settleBookDay,
                   NULL AS releaseLedgerId,
                   NULL AS receiptId,
                   NULL AS receiptOutcome
            FROM quota_ledger l
            LEFT JOIN gateway_call c ON c.request_id = l.reference_id
            WHERE l.account_id = #{accountId}
              AND l.action = #{settleAction}
              AND c.request_id IS NULL
            ORDER BY l.booked_at ASC, l.id ASC
            """)
    List<CallLedgerCheckDTO> findOrphanSettleLedgers(@Param("accountId") int accountId,
                                                     @Param("settleAction") String settleAction);

    // 核对日账单头、账单明细快照与当日结算流水的条数、金额及逐笔一致性（AC-09）。
    @Select("<script>" + """
            SELECT s.book_day AS bookDay,
                   s.status AS status,
                   s.line_count AS statementLineCount,
                   s.charged_points AS statementChargedPoints,
                   (SELECT COUNT(*) FROM statement_line sl WHERE sl.book_day = s.book_day) AS lineRowCount,
                   (SELECT COALESCE(SUM(sl.charged_points), 0) FROM statement_line sl WHERE sl.book_day = s.book_day) AS lineChargedPoints,
                   (SELECT COUNT(*) FROM quota_ledger l
                     WHERE l.account_id = #{accountId} AND l.action = #{settleAction} AND l.book_day = s.book_day
                   ) AS ledgerCount,
                   (SELECT COALESCE(SUM(l.charged_points), 0) FROM quota_ledger l
                     WHERE l.account_id = #{accountId} AND l.action = #{settleAction} AND l.book_day = s.book_day
                   ) AS ledgerChargedPoints,
                   (SELECT COUNT(*) FROM quota_ledger l
                     WHERE l.account_id = #{accountId} AND l.action = #{settleAction} AND l.book_day = s.book_day
                       AND NOT EXISTS (
                           SELECT 1 FROM statement_line sl
                           WHERE sl.book_day = s.book_day AND sl.ledger_id = l.id AND sl.charged_points = l.charged_points
                       )
                   ) AS missingInLinesCount,
                   (SELECT COUNT(*) FROM statement_line sl
                     WHERE sl.book_day = s.book_day
                       AND NOT EXISTS (
                           SELECT 1 FROM quota_ledger l
                           WHERE l.id = sl.ledger_id AND l.account_id = #{accountId}
                             AND l.action = #{settleAction} AND l.book_day = s.book_day
                       )
                   ) AS extraInLinesCount
            FROM daily_statement s
            <where>
                <if test="targetBookDay != null">s.book_day = #{targetBookDay}</if>
            </where>
            ORDER BY s.book_day DESC
            LIMIT #{limit}
            </script>
            """)
    List<StatementAuditDTO> findStatementAudits(@Param("accountId") int accountId,
                                                @Param("settleAction") String settleAction,
                                                @Param("targetBookDay") LocalDate targetBookDay,
                                                @Param("limit") int limit);

    // 查询指定入账日中与账单明细快照不一致的结算流水编号，用于填充差异证据。
    @Select("""
            SELECT ledger_id FROM (
                SELECT l.id AS ledger_id
                FROM quota_ledger l
                WHERE l.account_id = #{accountId} AND l.action = #{settleAction} AND l.book_day = #{bookDay}
                  AND NOT EXISTS (
                      SELECT 1 FROM statement_line sl
                      WHERE sl.book_day = #{bookDay} AND sl.ledger_id = l.id AND sl.charged_points = l.charged_points
                  )
                UNION
                SELECT sl.ledger_id AS ledger_id
                FROM statement_line sl
                WHERE sl.book_day = #{bookDay}
                  AND NOT EXISTS (
                      SELECT 1 FROM quota_ledger l
                      WHERE l.id = sl.ledger_id AND l.account_id = #{accountId}
                        AND l.action = #{settleAction} AND l.book_day = #{bookDay}
                        AND l.charged_points = sl.charged_points
                  )
            ) diff_ledgers
            ORDER BY ledger_id ASC
            LIMIT #{limit}
            """)
    List<String> findStatementMismatchLedgerIds(@Param("accountId") int accountId,
                                                @Param("settleAction") String settleAction,
                                                @Param("bookDay") LocalDate bookDay,
                                                @Param("limit") int limit);

    // 读取待核对发布的草稿日账单入账日列表。
    @Select("<script>" + """
            SELECT book_day FROM daily_statement
            WHERE status = 'DRAFT'
            <if test="targetBookDay != null">AND book_day = #{targetBookDay}</if>
            ORDER BY book_day ASC
            </script>
            """)
    List<LocalDate> findDraftStatementDays(@Param("targetBookDay") LocalDate targetBookDay);
}
