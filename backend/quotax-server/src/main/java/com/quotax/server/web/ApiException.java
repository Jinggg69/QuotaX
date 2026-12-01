package com.quotax.server.web;

import com.quotax.common.ApiErrorCodes;
import org.springframework.http.HttpStatus;

public class ApiException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    // 创建携带 HTTP 状态、错误码和消息的业务异常。
    public ApiException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    // 返回此异常对应的 HTTP 状态。
    public HttpStatus status() {
        return status;
    }

    // 返回供接口调用方识别的错误码。
    public String code() {
        return code;
    }

    // 生成核心业务尚未接入时的 501 异常。
    public static ApiException pending() {
        return new ApiException(HttpStatus.NOT_IMPLEMENTED, ApiErrorCodes.NOT_IMPLEMENTED, "核心业务待接入");
    }
}
