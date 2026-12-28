package com.quotax.common;

public final class ProviderBillConstants {
    public static final String PATH = "/provider-bills";
    public static final String BATCH = "/batch";
    public static final String BATCH_RECHECK = BATCH + "/recheck";
    public static final String AUDIT = "/audit";
    public static final String DAY = "/{date}";
    public static final String RECHECK = DAY + "/recheck";
    public static final String REVIEW = DAY + "/review";
    public static final String CURRENCY = "CNY";
    public static final int MAX_MODELS = 100;
    public static final int MAX_BATCH_DAYS = 31;
    public static final int MAX_DAYS = 90;
    public static final int AMOUNT_SCALE = 12;
    public static final String IMPORT = "IMPORT";
    public static final String CORRECT = "CORRECT";
    public static final String RECHECK_OPERATION = "RECHECK";
    public static final int MAX_REASON = 500;
    public static final String MODEL = "[a-z0-9][a-z0-9._-]{0,127}";
    public static final String AMOUNT = "(0|[1-9][0-9]{0,25})([.][0-9]{1,12})?";
    public static final String TOKENS = "0|[1-9][0-9]{0,29}";

    public enum Difference {
        MISSING_PROVIDER, MISSING_LOCAL, PENDING, INCOMPLETE, USAGE_MISMATCH, AMOUNT_MISMATCH
    }

    public enum Status { MATCHED, OPEN, REVIEWED }

    public enum AuditIssue { MISSING, CHANGED, OPEN }

    // 禁止实例化供应商账单常量类。
    private ProviderBillConstants() {}
}
