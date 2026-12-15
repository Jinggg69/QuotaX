package com.quotax.server.ratelimit;

import com.quotax.common.ApiErrorCodes;
import com.quotax.server.web.ApiException;
import org.springframework.http.HttpStatus;

public class RateLimitException extends ApiException {
    private final long retryAfterSeconds;

    // 将令牌不足转换成携带重试间隔的限流异常。
    public RateLimitException(long retryAfterSeconds) {
        super(HttpStatus.TOO_MANY_REQUESTS, ApiErrorCodes.RATE_LIMIT_EXCEEDED, "调用过于频繁，请稍后重试");
        this.retryAfterSeconds = retryAfterSeconds;
    }

    // 返回客户端再次提交前建议等待的秒数。
    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
