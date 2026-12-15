package com.quotax.server.ratelimit;

import java.util.LinkedHashMap;

import com.quotax.common.RateLimitConstants;

final class LocalTokenBuckets {
    // 每次放行将补满时刻向后推一个间隔，按最近放行顺序回收已满的桶。
    private final LinkedHashMap<String, Long> fullAt = new LinkedHashMap<>();
    private final long interval;
    private final long fillTime;

    // 采用与 Redis 一致的容量和补充速度初始化实例内限流器。
    LocalTokenBuckets(RateLimitProperties properties) {
        interval = properties.refillIntervalMs();
        fillTime = properties.capacity() * interval;
    }

    // 在容量上限内原子申请令牌，返回零或下次可重试的等待毫秒数。
    synchronized long acquire(String appId, long now) {
        Long deadline = fullAt.get(appId);
        if (deadline == null && fullAt.size() >= RateLimitConstants.MAX_LOCAL_APPS) {
            long wait = fullAt.firstEntry().getValue() - now;
            if (wait > 0) {
                return wait;
            }
            fullAt.pollFirstEntry();
        }
        long next = (deadline == null ? now : Math.max(now, deadline)) + interval;
        long wait = next - now - fillTime;
        if (wait > 0) {
            return wait;
        }
        fullAt.putLast(appId, next);
        return 0;
    }
}
