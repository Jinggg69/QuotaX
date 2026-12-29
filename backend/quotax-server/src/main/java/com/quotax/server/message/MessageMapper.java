package com.quotax.server.message;

import com.quotax.common.MessageConstants.Event;
import com.quotax.common.MessageConstants.Status;
import com.quotax.pojo.dto.CostAlertMessageDTO;
import com.quotax.pojo.entity.MessageClaimEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface MessageMapper {
    // 使用业务事件的唯一编号入队，避免在消息表中复制预警内容。
    @Insert("INSERT INTO message_outbox (id, event_type) VALUES (#{id}, #{event})")
    void enqueue(@Param("id") String id, @Param("event") Event event);

    // 只锁定最早到期的一条消息，跳过其他实例已锁定的行，重领时更换凭据。
    @Select("""
            SELECT id, UUID(), attempts + 1 FROM message_outbox
            WHERE due_at <= CURRENT_TIMESTAMP(6) ORDER BY due_at, id LIMIT 1 FOR UPDATE SKIP LOCKED
            """)
    MessageClaimEntity lockNext();

    // 领取和超时回收都占用一次机会，避免进程反复崩溃造成无限重试。
    @Update("""
            UPDATE message_outbox SET status='PUBLISHING', attempts=#{claim.attempts}, claim_id=#{claim.claimId},
                due_at=TIMESTAMPADD(SECOND, #{lease}, CURRENT_TIMESTAMP(6))
            WHERE id=#{claim.id}
            """)
    void claim(@Param("claim") MessageClaimEntity claim, @Param("lease") int lease);

    // 最后一次领取也超时时转入失败列表，由运营核实投递结果。
    @Update("""
            UPDATE message_outbox SET status='FAILED', due_at=NULL, claim_id=NULL, last_error='LEASE_EXPIRED'
            WHERE id=#{id}
            """)
    void expire(String id);

    // 发布成功后等待队列消费，超时仍可重领；已开始消费的任务不会被回写。
    @Update("""
            UPDATE message_outbox SET status='PUBLISHED', due_at=TIMESTAMPADD(SECOND, #{lease}, CURRENT_TIMESTAMP(6))
            WHERE id=#{claim.id} AND claim_id=#{claim.claimId} AND status='PUBLISHING'
            """)
    void published(@Param("claim") MessageClaimEntity claim, @Param("lease") int lease);

    // 消费可早于发布回执，只有持有本次凭据的一个消费者可以开始发送。
    @Update("""
            UPDATE message_outbox SET status='SENDING', due_at=TIMESTAMPADD(SECOND, #{lease}, CURRENT_TIMESTAMP(6))
            WHERE id=#{id} AND claim_id=#{claimId} AND status IN ('PUBLISHING','PUBLISHED')
                AND due_at > CURRENT_TIMESTAMP(6)
            """)
    int start(@Param("id") String id, @Param("claimId") String claimId, @Param("lease") int lease);

    // 从本地可信记录读取真实尝试次数。
    @Select("SELECT id, claim_id, attempts FROM message_outbox WHERE id=#{id}")
    MessageClaimEntity current(String id);

    // 仅向通知接收端提供触发时的预算和费用，不携带处置说明、应用名称或调用正文。
    @Select("""
            SELECT m.id, m.event_type, a.cost_day, b.app_id, a.budget_version, a.basis, a.alert_level,
                   a.threshold_percent, CAST(b.daily_cny AS CHAR), CAST(a.amount AS CHAR), a.bill_version, a.triggered_at
            FROM message_outbox m JOIN cost_alert a ON m.id=a.id JOIN cost_budget b ON b.version=a.budget_version
            WHERE m.id=#{id} AND m.event_type='COST_ALERT' AND m.claim_id=#{claimId} AND m.status='SENDING'
            """)
    CostAlertMessageDTO payload(MessageClaimEntity claim);

    // 完成后释放凭据，旧回执不能覆盖已重领或已投递的消息。
    @Update("""
            UPDATE message_outbox SET status='SENT', claim_id=NULL, due_at=NULL, last_error=NULL
            WHERE id=#{id} AND claim_id=#{claimId} AND status='SENDING'
            """)
    void sent(MessageClaimEntity claim);

    // 同时校验投递阶段和领取凭据，失败时只记录固定错误码。
    @Update("""
            UPDATE message_outbox SET status=IF(#{delay}=0,'FAILED','PENDING'), claim_id=NULL, last_error=#{error},
                due_at=IF(#{delay}=0, NULL, TIMESTAMPADD(SECOND, #{delay}, CURRENT_TIMESTAMP(6)))
            WHERE id=#{claim.id} AND claim_id=#{claim.claimId} AND status=#{stage}
            """)
    void fail(@Param("claim") MessageClaimEntity claim, @Param("stage") Status stage,
              @Param("delay") int delay, @Param("error") String error);
}
