package com.quotax.common;

import java.time.Duration;
import java.util.List;

public final class MessageConstants {
    public static final String PATH = "/messages";
    public static final String MONITOR = "/monitor";
    public static final String FAILED_COUNT = "/failed-count";
    public static final String RETRY = "/{id}/retry";
    public static final int WEEK_DAYS = 7;
    public static final int MONTH_DAYS = 30;
    public static final int PENDING_GRACE_SECONDS = 60;
    public static final int PAGE_SIZE = 20;
    public static final List<Integer> RETRY_SECONDS = List.of(10, 60, 300, 900);
    public static final int MAX_ATTEMPTS = RETRY_SECONDS.size() + 1;
    public static final int LEASE_SECONDS = 60;
    public static final int BATCH_SIZE = 20;
    public static final Duration WEBHOOK_TIMEOUT = Duration.ofSeconds(5);

    public enum Event { COST_ALERT }
    public enum Status { PENDING, PUBLISHING, PUBLISHED, SENDING, SENT, FAILED }

    // 禁止实例化消息常量类。
    private MessageConstants() {}
}
