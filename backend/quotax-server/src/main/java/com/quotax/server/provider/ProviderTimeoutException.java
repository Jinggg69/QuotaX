package com.quotax.server.provider;

public class ProviderTimeoutException extends RuntimeException {
    // 创建表示上游调用超时的运行时异常。
    public ProviderTimeoutException(String message) {
        super(message);
    }
}
