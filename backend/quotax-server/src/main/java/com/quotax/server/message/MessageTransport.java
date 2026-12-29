package com.quotax.server.message;

import com.quotax.pojo.entity.MessageClaimEntity;

@FunctionalInterface
interface MessageTransport {
    // 外部通道就绪后才开始领取，本地模式无需建立连接。
    default boolean ready() {
        return true;
    }

    // 在业务事务外发布本次领取的消息。
    void publish(MessageClaimEntity claim);
}
