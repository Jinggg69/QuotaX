package com.quotax.server.pricing;

import com.quotax.pojo.dto.SnapshotDTO;

/** Resolve a price once before reservation and persist the snapshot with the request. */
public interface PricingPolicy {
    // 读取指定路由当前的计价规则，供预占时保存价格快照。
    SnapshotDTO current(String routeCode);

    // 根据价格快照和输入输出用量上限计算预占点数。
    long reserve(SnapshotDTO price, long inputUpperBound, long outputLimit);
}
