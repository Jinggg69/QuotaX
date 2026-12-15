package com.quotax.server.ratelimit;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import com.quotax.common.RateLimitConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

@Service
@EnableConfigurationProperties(RateLimitProperties.class)
public class CallRateLimiter {
    private static final Logger log = LoggerFactory.getLogger(CallRateLimiter.class);
    private static final RedisScript<Long> SCRIPT = RedisScript.of(
            new ClassPathResource("redis/token-bucket.lua"), Long.class);
    private static final long HEALTHY = Long.MIN_VALUE;
    private final AtomicLong retryAt = new AtomicLong(HEALTHY);
    private final StringRedisTemplate redis;
    private final RateLimitProperties properties;
    private final LocalTokenBuckets local;
    private final LongSupplier millis;

    // 使用单调时钟控制 Redis 重试间隔与本地令牌补充。
    @Autowired
    public CallRateLimiter(StringRedisTemplate redis, RateLimitProperties properties) {
        this(redis, properties, () -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()));
    }

    // 注入可控时钟以验证故障切换与恢复。
    CallRateLimiter(StringRedisTemplate redis, RateLimitProperties properties, LongSupplier millis) {
        this.redis = redis;
        this.properties = properties;
        this.local = new LocalTokenBuckets(properties);
        this.millis = millis;
    }

    // 为应用申请一次新调用，放行返回零，拒绝时返回向上取整的重试秒数。
    public long retryAfterSeconds(String appId) {
        if (!properties.enabled()) {
            return 0;
        }
        return Math.ceilDiv(acquire(appId), 1000L);
    }

    // 优先执行共享令牌桶，故障期间每个冷却周期只允许一个请求探测 Redis。
    private long acquire(String appId) {
        long now = millis.getAsLong();
        long retry = retryAt.get();
        if (retry != HEALTHY && (now < retry || !retryAt.compareAndSet(retry, now + RateLimitConstants.REDIS_RETRY_MS))) {
            return local.acquire(appId, now);
        }
        try {
            Long wait = redis.execute(SCRIPT, List.of(RateLimitConstants.APP_KEY_PREFIX + appId),
                    Integer.toString(properties.capacity()), Integer.toString(properties.refillIntervalMs()));
            if (wait != null && wait >= 0) {
                if (retry != HEALTHY) {
                    retryAt.set(HEALTHY);
                    log.info("Redis rate limiting recovered");
                }
                return wait;
            }
            degrade("invalid script response");
        } catch (DataAccessException e) {
            degrade(e.getClass().getSimpleName());
        }
        return local.acquire(appId, millis.getAsLong());
    }

    // 仅在切入降级时告警，避免持续故障导致日志刷屏。
    private void degrade(String reason) {
        if (retryAt.getAndSet(millis.getAsLong() + RateLimitConstants.REDIS_RETRY_MS) == HEALTHY) {
            log.warn("Redis rate limiting unavailable, using local buckets: {}", reason);
        }
    }
}
