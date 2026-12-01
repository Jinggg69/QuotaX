package com.quotax.common;

import java.util.regex.Pattern;

public final class SecurityConstants {
    public static final String OPERATOR_ROLE = "OPERATOR";
    public static final String APPLICATION_ROLE = "APPLICATION";
    public static final String APPLICATION_AUTHORITY = "ROLE_" + APPLICATION_ROLE;
    public static final String API_KEY_SCHEME = "apiKey";
    public static final String OPERATOR_SESSION_SCHEME = "operatorSession";
    public static final String BEARER_PREFIX = "Bearer ";
    public static final String API_KEY_PREFIX = "qx_";
    public static final int API_KEY_RANDOM_BYTES = 32;
    public static final int API_KEY_DISPLAY_PREFIX_LENGTH = 12;
    public static final Pattern API_KEY_FORMAT = Pattern.compile(API_KEY_PREFIX + "[A-Za-z0-9_-]{43}");

    // 禁止实例化鉴权常量类。
    private SecurityConstants() {}
}
