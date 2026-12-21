package com.quotax.server.gateway;

import java.time.Instant;
import java.util.List;

import com.quotax.pojo.dto.ProviderTraceDTO;
import com.quotax.pojo.entity.GatewayCallEntity;
import com.quotax.pojo.entity.ProviderReceiptEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface CallMapper {
    String CALL_COLUMNS = """
            request_id AS requestId, app_id AS appId, idempotency_key AS idempotencyKey,
            route_code AS routeCode, request_fingerprint AS requestFingerprint,
            pricing_version AS pricingVersion, pricing_mode AS pricingMode,
            fixed_points AS fixedPoints, points_per_input_token AS pointsPerInputToken,
            points_per_output_token AS pointsPerOutputToken,
            reserved_points AS reservedPoints, charged_points AS chargedPoints,
            calculated_points AS calculatedPoints, input_tokens AS inputTokens,
            output_tokens AS outputTokens, provider_request_id AS providerRequestId,
            status, reserve_ledger_id AS reserveLedgerId, settlement_ledger_id AS settlementLedgerId,
            result_text AS resultText, reason,
            created_at AS createdAt, updated_at AS updatedAt,
            next_check_at AS nextCheckAt, settled_at AS settledAt,
            provider_type AS providerType, model_name AS modelName, upstream_response_id AS upstreamResponseId,
            upstream_model AS upstreamModel, finish_reason AS finishReason, latency_ms AS latencyMs
            """;

    String RECEIPT_COLUMNS = """
            id, provider_request_id AS providerRequestId, request_id AS requestId,
            outcome, input_tokens AS inputTokens, output_tokens AS outputTokens,
            result_text AS resultText, reason, received_at AS receivedAt
            """;

    // 按应用和幂等键查询已有调用记录。
    @Select("SELECT " + CALL_COLUMNS + """
            FROM gateway_call
            WHERE app_id = #{appId} AND idempotency_key = #{idempotencyKey}
            """)
    GatewayCallEntity findByIdempotencyKey(@Param("appId") String appId,
                                           @Param("idempotencyKey") String idempotencyKey);

    // 在事务内锁定并查询应用与幂等键对应的调用记录。
    @Select("SELECT " + CALL_COLUMNS + """
            FROM gateway_call
            WHERE app_id = #{appId} AND idempotency_key = #{idempotencyKey}
            FOR UPDATE
            """)
    GatewayCallEntity findByIdempotencyKeyForUpdate(@Param("appId") String appId,
                                                    @Param("idempotencyKey") String idempotencyKey);

    // 按应用和请求编号查询调用记录，确保跨应用数据隔离。
    @Select("SELECT " + CALL_COLUMNS + """
            FROM gateway_call
            WHERE app_id = #{appId} AND request_id = #{requestId}
            """)
    GatewayCallEntity findByAppAndRequestId(@Param("appId") String appId,
                                            @Param("requestId") String requestId);

    // 按全局请求编号读取调用记录。
    @Select("SELECT " + CALL_COLUMNS + " FROM gateway_call WHERE request_id = #{requestId}")
    GatewayCallEntity findByRequestId(@Param("requestId") String requestId);

    // 在事务内锁定并读取指定请求编号的调用记录。
    @Select("SELECT " + CALL_COLUMNS + " FROM gateway_call WHERE request_id = #{requestId} FOR UPDATE")
    GatewayCallEntity findByRequestIdForUpdate(@Param("requestId") String requestId);

    // 写入预占成功后的初始调用记录。
    @Insert("""
            INSERT INTO gateway_call (
                request_id, app_id, idempotency_key, route_code, request_fingerprint,
                pricing_version, pricing_mode, fixed_points, points_per_input_token, points_per_output_token,
                reserved_points, charged_points, calculated_points, input_tokens, output_tokens,
                provider_request_id, status, reserve_ledger_id, settlement_ledger_id, result_text, reason,
                created_at, updated_at, next_check_at, settled_at, provider_type, model_name
            ) VALUES (
                #{requestId}, #{appId}, #{idempotencyKey}, #{routeCode}, #{requestFingerprint},
                #{pricingVersion}, #{pricingMode}, #{fixedPoints}, #{pointsPerInputToken}, #{pointsPerOutputToken},
                #{reservedPoints}, #{chargedPoints,jdbcType=BIGINT}, #{calculatedPoints,jdbcType=BIGINT},
                #{inputTokens,jdbcType=BIGINT}, #{outputTokens,jdbcType=BIGINT},
                #{providerRequestId}, #{status}, #{reserveLedgerId}, #{settlementLedgerId,jdbcType=CHAR},
                #{resultText,jdbcType=LONGVARCHAR}, #{reason,jdbcType=VARCHAR},
                #{createdAt}, #{updatedAt}, #{nextCheckAt,jdbcType=TIMESTAMP}, #{settledAt,jdbcType=TIMESTAMP},
                #{providerType}, #{modelName,jdbcType=VARCHAR}
            )
            """)
    void insertCall(GatewayCallEntity call);

    // 记录外部响应编号和耗时，保留预占时的本地派发编号及模型快照。
    @Update("""
            UPDATE gateway_call
            SET upstream_response_id = #{trace.responseId}, upstream_model = #{trace.model},
                finish_reason = #{trace.finishReason}, latency_ms = #{trace.latencyMs}
            WHERE request_id = #{requestId}
            """)
    void saveTrace(@Param("requestId") String requestId, @Param("trace") ProviderTraceDTO trace);

    // 通过状态条件 CAS 抢占调用派发权，将状态从预占推进至处理中。
    @Update("""
            UPDATE gateway_call
            SET status = #{nextStatus}, updated_at = #{updatedAt}
            WHERE request_id = #{requestId} AND status = #{expectedStatus}
            """)
    int markInFlight(@Param("requestId") String requestId,
                     @Param("expectedStatus") String expectedStatus,
                     @Param("nextStatus") String nextStatus,
                     @Param("updatedAt") Instant updatedAt);

    // 将调用更新为已结算终态并保存计量、实扣与业务结果。
    @Update("""
            UPDATE gateway_call
            SET status = 'SETTLED',
                charged_points = #{chargedPoints},
                calculated_points = #{calculatedPoints},
                input_tokens = #{inputTokens,jdbcType=BIGINT},
                output_tokens = #{outputTokens,jdbcType=BIGINT},
                settlement_ledger_id = #{settlementLedgerId},
                result_text = #{resultText,jdbcType=LONGVARCHAR},
                reason = NULL,
                updated_at = #{updatedAt},
                next_check_at = NULL,
                settled_at = #{settledAt}
            WHERE request_id = #{requestId}
            """)
    void updateSettled(@Param("requestId") String requestId,
                       @Param("chargedPoints") long chargedPoints,
                       @Param("calculatedPoints") long calculatedPoints,
                       @Param("inputTokens") Long inputTokens,
                       @Param("outputTokens") Long outputTokens,
                       @Param("settlementLedgerId") String settlementLedgerId,
                       @Param("resultText") String resultText,
                       @Param("updatedAt") Instant updatedAt,
                       @Param("settledAt") Instant settledAt);

    // 将调用更新为已释放终态并记录释放流水编号与原因。
    @Update("""
            UPDATE gateway_call
            SET status = 'RELEASED',
                charged_points = 0,
                calculated_points = 0,
                settlement_ledger_id = #{settlementLedgerId},
                reason = #{reason,jdbcType=VARCHAR},
                updated_at = #{updatedAt},
                next_check_at = NULL,
                settled_at = #{settledAt}
            WHERE request_id = #{requestId}
            """)
    void updateReleased(@Param("requestId") String requestId,
                        @Param("settlementLedgerId") String settlementLedgerId,
                        @Param("reason") String reason,
                        @Param("updatedAt") Instant updatedAt,
                        @Param("settledAt") Instant settledAt);

    // 将调用标记为待核验状态，保留冻结额度并记录下次核验时间。
    @Update("""
            UPDATE gateway_call
            SET status = 'PENDING_REVIEW',
                calculated_points = #{calculatedPoints,jdbcType=BIGINT},
                input_tokens = #{inputTokens,jdbcType=BIGINT},
                output_tokens = #{outputTokens,jdbcType=BIGINT},
                result_text = #{resultText,jdbcType=LONGVARCHAR},
                reason = #{reason,jdbcType=VARCHAR},
                updated_at = #{updatedAt},
                next_check_at = #{nextCheckAt,jdbcType=TIMESTAMP}
            WHERE request_id = #{requestId}
            """)
    void updatePendingReview(@Param("requestId") String requestId,
                             @Param("calculatedPoints") Long calculatedPoints,
                             @Param("inputTokens") Long inputTokens,
                             @Param("outputTokens") Long outputTokens,
                             @Param("resultText") String resultText,
                             @Param("reason") String reason,
                             @Param("updatedAt") Instant updatedAt,
                             @Param("nextCheckAt") Instant nextCheckAt);

    // 按上游请求编号读取已持久化的回执记录。
    @Select("SELECT " + RECEIPT_COLUMNS + " FROM provider_receipt WHERE provider_request_id = #{providerRequestId}")
    ProviderReceiptEntity findReceiptByProviderRequestId(@Param("providerRequestId") String providerRequestId);

    // 写入上游返回的可信回执记录。
    @Insert("""
            INSERT INTO provider_receipt (
                id, provider_request_id, request_id, outcome,
                input_tokens, output_tokens, result_text, reason, received_at
            ) VALUES (
                #{id}, #{providerRequestId}, #{requestId}, #{outcome},
                #{inputTokens,jdbcType=BIGINT}, #{outputTokens,jdbcType=BIGINT},
                #{resultText,jdbcType=LONGVARCHAR}, #{reason,jdbcType=VARCHAR}, #{receivedAt}
            )
            """)
    void insertReceipt(ProviderReceiptEntity receipt);

    // 查询到期的待核验调用以及超期滞留的预占或处理中调用。
    @Select("SELECT " + CALL_COLUMNS + """
            FROM gateway_call
            WHERE (status = 'PENDING_REVIEW' AND next_check_at IS NOT NULL AND next_check_at <= #{now})
               OR (status IN ('RESERVED', 'IN_FLIGHT') AND updated_at <= #{staleBefore})
            ORDER BY created_at ASC, request_id ASC
            LIMIT #{limit}
            """)
    List<GatewayCallEntity> findDueForRecovery(@Param("now") Instant now,
                                               @Param("staleBefore") Instant staleBefore,
                                               @Param("limit") int limit);

    // 按可选的应用、发起时间区间和状态筛选调用记录，按发起时间倒序返回。
    @Select("<script>SELECT " + CALL_COLUMNS + """
            FROM gateway_call
            <where>
                <if test="appId != null">AND app_id = #{appId}</if>
                <if test="from != null">AND created_at &gt;= #{from}</if>
                <if test="to != null">AND created_at &lt; #{to}</if>
                <if test="status != null">AND status = #{status}</if>
            </where>
            ORDER BY created_at DESC, request_id DESC
            LIMIT #{limit}
            </script>
            """)
    List<GatewayCallEntity> findUsage(@Param("appId") String appId,
                                      @Param("from") Instant from,
                                      @Param("to") Instant to,
                                      @Param("status") String status,
                                      @Param("limit") int limit);
}
