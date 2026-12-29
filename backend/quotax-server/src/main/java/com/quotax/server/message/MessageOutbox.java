package com.quotax.server.message;

import com.quotax.common.MessageConstants.Event;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MessageOutbox {
    private final MessageMapper mapper;
    private final boolean enabled;

    // 默认只保留站内预警，启用后才为新事件创建投递任务。
    MessageOutbox(MessageMapper mapper, @Value("${quotax.messages.enabled:false}") boolean enabled) {
        this.mapper = mapper;
        this.enabled = enabled;
    }

    // 强制加入业务事务，事件与其来源同时提交或回滚。
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(Event event, String id) {
        if (enabled) mapper.enqueue(id, event);
    }
}
