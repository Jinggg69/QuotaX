package com.quotax.common;

public final class ApiPaths {
    public static final String ADMIN_V1 = "/admin/v1";
    public static final String APPLICATION_V1 = "/v1";
    public static final String ADMIN_CALL_ESTIMATE = ADMIN_V1 + "/calls/{routeCode}/estimate";
    public static final String ADMIN_SESSION = ADMIN_V1 + "/session";

    // 禁止实例化路由常量类。
    private ApiPaths() {}
}
