package com.quotax.common;

public final class ApiErrorCodes {
    public static final String MESSAGE_NOT_FOUND = "MESSAGE_NOT_FOUND";
    public static final String MESSAGE_RETRY_CONFLICT = "MESSAGE_RETRY_CONFLICT";
    public static final String MESSAGES_DISABLED = "MESSAGES_DISABLED";
    public static final String COST_BUDGET_CONFLICT = "COST_BUDGET_CONFLICT";
    public static final String COST_ALERT_NOT_FOUND = "COST_ALERT_NOT_FOUND";
    public static final String COST_ALERT_ALREADY_RESOLVED = "COST_ALERT_ALREADY_RESOLVED";
    public static final String PROVIDER_BILL_NOT_FOUND = "PROVIDER_BILL_NOT_FOUND";
    public static final String PROVIDER_BILL_CONFLICT = "PROVIDER_BILL_CONFLICT";
    public static final String MODEL_PRICE_CONFLICT = "MODEL_PRICE_CONFLICT";
    public static final String APP_NOT_FOUND = "APP_NOT_FOUND";
    public static final String KEY_NOT_FOUND = "KEY_NOT_FOUND";
    public static final String QUOTA_ACCOUNT_NOT_FOUND = "QUOTA_ACCOUNT_NOT_FOUND";
    public static final String GRANT_CONFLICT = "GRANT_CONFLICT";
    public static final String QUOTA_LIMIT_EXCEEDED = "QUOTA_LIMIT_EXCEEDED";
    public static final String INSUFFICIENT_QUOTA = "INSUFFICIENT_QUOTA";
    public static final String RATE_LIMIT_EXCEEDED = "RATE_LIMIT_EXCEEDED";
    public static final String ROUTE_NOT_FOUND = "ROUTE_NOT_FOUND";
    public static final String CALL_NOT_FOUND = "CALL_NOT_FOUND";
    public static final String IDEMPOTENCY_CONFLICT = "IDEMPOTENCY_CONFLICT";
    public static final String DEMO_MODE_DISABLED = "DEMO_MODE_DISABLED";
    public static final String STATEMENT_NOT_FOUND = "STATEMENT_NOT_FOUND";
    public static final String STATEMENT_DAY_NOT_CLOSED = "STATEMENT_DAY_NOT_CLOSED";
    public static final String RECON_DIFF_NOT_FOUND = "RECON_DIFF_NOT_FOUND";
    public static final String RECON_ACTION_CONFLICT = "RECON_ACTION_CONFLICT";
    public static final String RECON_ACTION_NOT_ALLOWED = "RECON_ACTION_NOT_ALLOWED";
    public static final String INVALID_REQUEST = "INVALID_REQUEST";
    public static final String NOT_IMPLEMENTED = "NOT_IMPLEMENTED";
    public static final String UNAUTHENTICATED = "UNAUTHENTICATED";
    public static final String FORBIDDEN = "FORBIDDEN";

    // 禁止实例化接口错误码常量类。
    private ApiErrorCodes() {}
}
