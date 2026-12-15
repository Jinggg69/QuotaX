package com.quotax.server.ratelimit;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import com.quotax.common.RateLimitConstants;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class CallRateLimiterTest {
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final AtomicLong now = new AtomicLong();

    // 非法容量或补充间隔必须在服务启动时被拒绝。
    @Test
    void rejectsInvalidConfiguration() {
        new ApplicationContextRunner().withUserConfiguration(CallRateLimiter.class)
                .withBean(StringRedisTemplate.class, () -> redis)
                .withPropertyValues("quotax.rate-limit.capacity=0", "quotax.rate-limit.refill-interval-ms=60001")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasStackTraceContaining("capacity").hasStackTraceContaining("refillIntervalMs"));
    }

    // 关闭限流时不访问 Redis，也不消耗本地令牌。
    @Test
    void disabledSkipsRedis() {
        var limiter = new CallRateLimiter(redis, new RateLimitProperties(false, 1, 5000));
        assertThat(limiter.retryAfterSeconds("a")).isZero();
        assertThat(limiter.retryAfterSeconds("a")).isZero();
        verifyNoInteractions(redis);
    }

    // 验证 Redis 故障时本地容量、部分补充、应用隔离和冷却后的恢复。
    @Test
    void fallsBackAndProbesAfterCooldown() {
        var limiter = new CallRateLimiter(redis, new RateLimitProperties(true, 2, 2000), now::get);
        var keys = List.of(RateLimitConstants.APP_KEY_PREFIX + "a");
        when(redis.execute(ArgumentMatchers.<RedisScript<Long>>any(), eq(keys), eq("2"), eq("2000")))
                .thenThrow(new RedisConnectionFailureException("offline"))
                .thenReturn(1001L, 0L);
        assertThat(limiter.retryAfterSeconds("a")).isZero();
        assertThat(limiter.retryAfterSeconds("a")).isZero();
        assertThat(limiter.retryAfterSeconds("a")).isEqualTo(2);
        assertThat(limiter.retryAfterSeconds("b")).isZero();
        now.set(1999);
        assertThat(limiter.retryAfterSeconds("a")).isOne();
        now.set(2000);
        assertThat(limiter.retryAfterSeconds("a")).isZero();
        verify(redis).execute(ArgumentMatchers.<RedisScript<Long>>any(), eq(keys), eq("2"), eq("2000"));
        verifyNoMoreInteractions(redis);
        now.set(RateLimitConstants.REDIS_RETRY_MS);
        assertThat(limiter.retryAfterSeconds("a")).isEqualTo(2);
        assertThat(limiter.retryAfterSeconds("a")).isZero();
    }

    // 活跃应用达到本地上限时不会被新应用挤出，桶补满后允许回收。
    @Test
    void boundsFallbackWithoutResettingActiveBuckets() {
        var local = new LocalTokenBuckets(new RateLimitProperties(true, 1, 100));
        for (int i = 0; i < RateLimitConstants.MAX_LOCAL_APPS; i++) {
            assertThat(local.acquire(Integer.toString(i), 0)).isZero();
        }
        assertThat(local.acquire("new", 10)).isEqualTo(90);
        assertThat(local.acquire("0", 20)).isEqualTo(80);
        assertThat(local.acquire("new", 100)).isZero();
    }
}
