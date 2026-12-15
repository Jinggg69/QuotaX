package com.quotax.server.ratelimit;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import com.quotax.common.RateLimitConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@EnabledIfEnvironmentVariable(named = "QUOTAX_TEST_REDIS_PORT", matches = "[0-9]+")
class RedisRateLimitTest {
    private final String app = UUID.randomUUID().toString();
    private final String other = UUID.randomUUID().toString();
    private final String key = RateLimitConstants.APP_KEY_PREFIX + app;
    private final int port = Integer.parseInt(System.getenv("QUOTAX_TEST_REDIS_PORT"));
    private final LettuceConnectionFactory first = new LettuceConnectionFactory("127.0.0.1", port);
    private final LettuceConnectionFactory second = new LettuceConnectionFactory("127.0.0.1", port);
    private StringRedisTemplate redis;

    // 分别建立两个客户端连接，模拟两个后端实例。
    @BeforeEach
    void connect() {
        first.afterPropertiesSet();
        second.afterPropertiesSet();
        redis = new StringRedisTemplate(first);
    }

    // 仅删除当前测试的随机应用键并关闭连接。
    @AfterEach
    void close() {
        try {
            redis.delete(List.of(key, RateLimitConstants.APP_KEY_PREFIX + other));
        } finally {
            first.destroy();
            second.destroy();
        }
    }

    // 两个客户端并发访问同一应用时放行总数受共享桶限制，另一应用独立计数。
    @Test
    void concurrentClientsShareCapacity() throws Exception {
        var rules = new RateLimitProperties(true, 5, 30_000);
        var a = new CallRateLimiter(redis, rules);
        var b = new CallRateLimiter(new StringRedisTemplate(second), rules);
        var requests = IntStream.range(0, 40)
                .mapToObj(i -> (Callable<Long>) () -> (i % 2 == 0 ? a : b).retryAfterSeconds(app)).toList();
        try (var workers = Executors.newFixedThreadPool(10)) {
            int passed = 0;
            for (var response : workers.invokeAll(requests)) {
                if (response.get() == 0) {
                    passed++;
                }
            }
            assertThat(passed).isEqualTo(rules.capacity());
        }
        assertThat(redis.getExpire(key)).isPositive();
        assertThat(b.retryAfterSeconds(other)).isZero();
        assertThat(redis.hasKey(RateLimitConstants.APP_KEY_PREFIX + other)).isTrue();
    }

    // 持续重试仍能积累足够的进度，停止访问后键会自然过期。
    @Test
    void refillsDespiteRejectedRetriesAndExpires() {
        var limiter = new CallRateLimiter(redis, new RateLimitProperties(true, 2, 500));
        assertThat(limiter.retryAfterSeconds(app)).isZero();
        assertThat(limiter.retryAfterSeconds(app)).isZero();
        assertThat(limiter.retryAfterSeconds(app)).isOne();
        assertThat(redis.hasKey(key)).isTrue();
        await().atMost(Duration.ofSeconds(3)).until(() -> limiter.retryAfterSeconds(app) == 0);
        await().atMost(Duration.ofSeconds(3)).until(() -> !redis.hasKey(key));
    }
}
