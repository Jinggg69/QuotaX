package com.quotax.server.message;

import java.time.Instant;
import java.util.List;

import com.quotax.common.MessageConstants;
import com.quotax.common.MessageConstants.Status;
import com.quotax.pojo.vo.MessageBacklogVO;
import com.quotax.pojo.vo.MessageDayVO;
import com.quotax.pojo.vo.MessageFailureVO;
import com.quotax.pojo.vo.MessageVO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface MessageAdminMapper {
    String SOURCE = """
            LEFT JOIN cost_alert a ON m.event_type='COST_ALERT' AND a.id=m.id
            LEFT JOIN cost_budget b ON b.version=a.budget_version
            """;
    String SCOPED_SOURCE = " FROM message_outbox m <if test='appId != null'>" + SOURCE + "</if> ";
    String OVERDUE = "m.due_at &lt;= #{asOf} AND (m.status!='PENDING' OR m.due_at &lt;= TIMESTAMPADD(SECOND, -"
            + MessageConstants.PENDING_GRACE_SECONDS + ", #{asOf}))";
    String FILTER = """
            <where>
                <if test="status != null">AND m.status=#{status}</if>
                <if test="appId != null">AND b.app_id=#{appId}</if>
            """ + "<if test='asOf != null'>AND " + OVERDUE + "</if></where> ";

    // 使用与队列领取相同的数据库时钟，保证超时统计和分页共用判定时点。
    @Select("SELECT CURRENT_TIMESTAMP(6)")
    Instant now();

    // 团队汇总只查消息表，单应用统计沿用预警关联的预算版本。
    @Select("<script>SELECT COUNT(*)" + SCOPED_SOURCE + FILTER + "</script>")
    long count(@Param("status") Status status, @Param("appId") String appId, @Param("asOf") Instant asOf);

    // 按入队时间稳定分页，只显示待投递的重试时间，不暴露领取凭据或渠道配置。
    @Select("""
            <script>
            SELECT m.id, m.event_type, m.status, m.attempts, m.last_error,
                   IF(m.status='PENDING',m.due_at,NULL), m.retry_count, m.retried_by, m.retried_at,
                   m.created_at, m.updated_at, a.cost_day, a.basis, a.alert_level, a.threshold_percent,
                   b.app_id, src.display_name
            FROM message_outbox m
            """ + SOURCE + """
            LEFT JOIN cost_alert_source src ON src.alert_id=a.id AND src.dimension='APPLICATION'
                AND src.rank_no=1 AND b.app_id IS NOT NULL
            """ + FILTER + "ORDER BY m.created_at DESC, m.id DESC LIMIT #{limit} OFFSET #{offset}</script>")
    List<MessageVO> list(@Param("status") Status status, @Param("appId") String appId, @Param("asOf") Instant asOf,
                         @Param("limit") int limit, @Param("offset") long offset);

    // 未完成消息均有到期时间，正常退避不算超时，已领取的消息按租约到期判断。
    @Select("""
            <script>
            SELECT COUNT(CASE WHEN m.status='PENDING' THEN 1 END),
                   COUNT(CASE WHEN m.status!='PENDING' THEN 1 END),
            """ + "COUNT(CASE WHEN " + OVERDUE + " THEN 1 END), MIN(m.created_at)" + SCOPED_SOURCE + """
            WHERE m.due_at IS NOT NULL <if test="appId != null">AND b.app_id=#{appId}</if>
            </script>
            """)
    MessageBacklogVO backlog(@Param("appId") String appId, @Param("asOf") Instant asOf);

    // 仅归类当前失败消息的固定错误码，未知内容统一合并，不透传原文。
    @Select("""
            <script>
            SELECT CASE WHEN REGEXP_LIKE(m.last_error,
                '^(HTTP_[0-9]{3}|PUBLISH_ERROR|LEASE_EXPIRED|TIMEOUT|NETWORK|SEND_ERROR|MISSING_EVENT)$', 'c')
                THEN m.last_error ELSE 'UNKNOWN' END AS reason, COUNT(*) AS failures
            """ + SCOPED_SOURCE + """
            WHERE m.status='FAILED' <if test="appId != null">AND b.app_id=#{appId}</if>
            GROUP BY reason ORDER BY failures DESC, reason
            </script>
            """)
    List<MessageFailureVO> failures(@Param("appId") String appId);

    // 按上海首次入队日汇总最新状态，人工重试不会生成第二条统计记录。
    @Select("""
            <script>
            SELECT DATE(CONVERT_TZ(m.created_at, '+00:00', '+08:00')) AS queued_day,
                   COUNT(CASE WHEN m.status='SENT' THEN 1 END),
                   COUNT(CASE WHEN m.status='FAILED' THEN 1 END), COUNT(m.due_at)
            """ + SCOPED_SOURCE + """
            WHERE m.created_at &gt;= #{start} AND m.created_at &lt;= #{asOf}
                <if test="appId != null">AND b.app_id=#{appId}</if>
            GROUP BY queued_day ORDER BY queued_day
            </script>
            """)
    List<MessageDayVO> daily(@Param("appId") String appId, @Param("start") Instant start, @Param("asOf") Instant asOf);

    // 按失败轮次原子重置尝试次数，同时记录最近一次人工重试的操作人和时间。
    @Update("""
            UPDATE message_outbox SET status='PENDING', attempts=0, due_at=CURRENT_TIMESTAMP(6),
                retry_count=retry_count+1, retried_by=#{operator}, retried_at=CURRENT_TIMESTAMP(6)
            WHERE id=#{id} AND status='FAILED' AND retry_count=#{retryCount}
            """)
    int retry(@Param("id") String id, @Param("retryCount") int retryCount, @Param("operator") String operator);

    // 区分消息不存在和状态已变化。
    @Select("SELECT EXISTS(SELECT 1 FROM message_outbox WHERE id=#{id})")
    boolean exists(String id);
}
