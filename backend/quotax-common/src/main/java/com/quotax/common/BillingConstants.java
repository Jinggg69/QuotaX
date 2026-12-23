package com.quotax.common;

public final class BillingConstants {
    public static final String STATUS_PREVIEW = "PREVIEW";
    public static final String STATUS_DRAFT = "DRAFT";
    public static final String STATUS_PUBLISHED = "PUBLISHED";

    public static final String GENERATE_CRON = "0 10 0 * * *";
    public static final String GENERATE_ZONE = "Asia/Shanghai";
    public static final int CATCH_UP_DAYS = 7;

    public static final String OVERVIEW_PATH = "/overview";
    public static final int OVERVIEW_DAYS = 30;
    public static final int RECENT_CALLS = 5;
    public static final int USAGE_MAX_ROWS = 200;
    public static final int STATEMENT_MAX_ROWS = 90;

    // 禁止实例化账单常量类。
    private BillingConstants() {}
}
