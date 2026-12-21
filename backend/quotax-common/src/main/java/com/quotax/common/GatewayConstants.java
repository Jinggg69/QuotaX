package com.quotax.common;

public final class GatewayConstants {
    public static final String MOCK_PROVIDER = "mock";
    public static final String DEEPSEEK_PROVIDER = "deepseek";
    public static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    public static final int IDEMPOTENCY_KEY_MAX_LENGTH = 128;

    public static final String ROUTE_SUMMARY = "summary";
    public static final String ROUTE_CLASSIFY = "classify";

    public static final String SUMMARY_PRICING_VERSION = "summary-v1";
    public static final String CLASSIFY_PRICING_VERSION = "classify-v1";

    public static final long SUMMARY_POINTS_PER_INPUT_TOKEN = 1L;
    public static final long SUMMARY_POINTS_PER_OUTPUT_TOKEN = 2L;
    public static final long CLASSIFY_FIXED_POINTS = 5L;

    public static final int SUMMARY_MAX_TEXT_LENGTH = 4000;
    public static final int SUMMARY_MAX_OUTPUT_TOKENS = 2000;
    public static final int CLASSIFY_MAX_TEXT_LENGTH = 2000;

    public static final long RECOVERY_INTERVAL_SECONDS = 30L;
    public static final long OVERDUE_REVIEW_HOURS = 24L;
    public static final long DISPATCH_STALE_SECONDS = 60L;

    // 禁止实例化网关常量类。
    private GatewayConstants() {}
}
