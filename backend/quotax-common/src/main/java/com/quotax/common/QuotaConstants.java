package com.quotax.common;

import java.time.ZoneId;

public final class QuotaConstants {
    public static final int SHARED_ACCOUNT_ID = 1;
    public static final String GRANT_POINTS_PATTERN = "[1-9][0-9]{0,18}";
    public static final String GRANT_ACTION = "GRANT";
    public static final ZoneId BOOKING_ZONE = ZoneId.of("Asia/Shanghai");

    // 禁止实例化额度常量类。
    private QuotaConstants() {}
}
