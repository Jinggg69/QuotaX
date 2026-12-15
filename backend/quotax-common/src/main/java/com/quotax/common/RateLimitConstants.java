package com.quotax.common;

public final class RateLimitConstants {
    public static final String APP_KEY_PREFIX = "quotax:rate-limit:v1:app:";
    public static final int MAX_CAPACITY = 10_000;
    public static final int MAX_REFILL_INTERVAL_MS = 60_000;
    public static final int MAX_LOCAL_APPS = 4096;
    public static final long REDIS_RETRY_MS = 5000;

    // 禁止实例化限流规则常量类。
    private RateLimitConstants() {}
}
