package com.quotax.server.message;

import com.quotax.common.MessageConstants.Status;
import com.quotax.pojo.entity.MessageClaimEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import static com.quotax.common.MessageConstants.*;

@Service
class MessageQueue {
    private final MessageMapper mapper;

    // 仅在领取和开始消费时开启短事务，网络请求不持有数据库锁。
    MessageQueue(MessageMapper mapper) {
        this.mapper = mapper;
    }

    // 到期或中途退出的任务重新领取，超过次数上限的记录停止自动派发。
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MessageClaimEntity claim() {
        var claim = mapper.lockNext();
        if (claim == null) return null;
        if (claim.attempts() > MAX_ATTEMPTS) {
            mapper.expire(claim.id());
            return null;
        }
        mapper.claim(claim, LEASE_SECONDS);
        return claim;
    }

    // 竞争成功后返回本次发送依据，重复、迟到或未知的消息直接忽略。
    @Transactional
    public MessageClaimEntity begin(String id, String claimId) {
        return mapper.start(id, claimId, LEASE_SECONDS) == 1 ? mapper.current(id) : null;
    }

    // 按本轮领取次数逐级延迟，耗尽后等待人工重试。
    void fail(MessageClaimEntity claim, Status stage, String error) {
        int delay = claim.attempts() >= MAX_ATTEMPTS ? 0 : RETRY_SECONDS.get(claim.attempts() - 1);
        mapper.fail(claim, stage, delay, error);
    }
}
