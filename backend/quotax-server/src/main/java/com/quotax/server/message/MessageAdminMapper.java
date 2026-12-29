package com.quotax.server.message;

import java.util.List;

import com.quotax.common.MessageConstants.Status;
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
    String FILTER = """
            <where>
                <if test="status != null">AND m.status=#{status}</if>
                <if test="appId != null">AND b.app_id=#{appId}</if>
            </where>
            """;

    // 团队汇总只查消息表，单应用统计沿用预警关联的预算版本。
    @Select("<script>SELECT COUNT(*) FROM message_outbox m <if test='appId != null'>" + SOURCE
            + "</if>" + FILTER + "</script>")
    long count(@Param("status") Status status, @Param("appId") String appId);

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
    List<MessageVO> list(@Param("status") Status status, @Param("appId") String appId,
                         @Param("limit") int limit, @Param("offset") long offset);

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
