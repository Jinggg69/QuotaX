package com.quotax.server.web;

import com.quotax.common.ApiErrorCodes;
import com.quotax.pojo.vo.ApiErrorVO;
import com.quotax.server.ratelimit.RateLimitException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.bind.MethodArgumentNotValidException;

@RestControllerAdvice
class ApiErrors {
    // 以整秒返回限流重试间隔，保留统一的业务错误格式。
    @ExceptionHandler(RateLimitException.class)
    ResponseEntity<ApiErrorVO> rateLimited(RateLimitException e) {
        return ResponseEntity.status(e.status())
                .header(HttpHeaders.RETRY_AFTER, Long.toString(e.retryAfterSeconds()))
                .body(new ApiErrorVO(e.code(), e.getMessage()));
    }

    // 将业务异常转换成对应的 HTTP 状态和错误响应。
    @ExceptionHandler(ApiException.class)
    ResponseEntity<ApiErrorVO> business(ApiException e) {
        return ResponseEntity.status(e.status()).body(new ApiErrorVO(e.code(), e.getMessage()));
    }

    // 将请求绑定和参数校验错误转换成统一的 400 响应。
    @ExceptionHandler({HttpMessageNotReadableException.class, ServletRequestBindingException.class,
            MethodArgumentTypeMismatchException.class, MethodArgumentNotValidException.class,
            HandlerMethodValidationException.class})
    ResponseEntity<ApiErrorVO> badRequest() {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ApiErrorVO(ApiErrorCodes.INVALID_REQUEST, "请求参数无效或缺少必要字段"));
    }
}
