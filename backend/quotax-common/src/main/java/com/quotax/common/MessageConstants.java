package com.quotax.common;

public final class MessageConstants {
    public enum Event { COST_ALERT }
    public enum Status { PENDING, PUBLISHING, PUBLISHED, SENDING, SENT, FAILED }

    // 禁止实例化消息常量类。
    private MessageConstants() {}
}
