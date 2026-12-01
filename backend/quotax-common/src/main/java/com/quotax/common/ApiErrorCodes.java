package com.quotax.common;

public final class ApiErrorCodes {
    public static final String APP_NOT_FOUND = "APP_NOT_FOUND";
    public static final String KEY_NOT_FOUND = "KEY_NOT_FOUND";
    public static final String QUOTA_ACCOUNT_NOT_FOUND = "QUOTA_ACCOUNT_NOT_FOUND";
    public static final String GRANT_CONFLICT = "GRANT_CONFLICT";
    public static final String QUOTA_LIMIT_EXCEEDED = "QUOTA_LIMIT_EXCEEDED";
    public static final String INVALID_REQUEST = "INVALID_REQUEST";
    public static final String NOT_IMPLEMENTED = "NOT_IMPLEMENTED";
    public static final String UNAUTHENTICATED = "UNAUTHENTICATED";
    public static final String FORBIDDEN = "FORBIDDEN";

    // 禁止实例化接口错误码常量类。
    private ApiErrorCodes() {}
}
