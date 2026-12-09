package com.quotax.server.pricing;

import com.quotax.pojo.dto.ParametersDTO;
import com.quotax.pojo.dto.ReceiptDTO;
import com.quotax.pojo.dto.SnapshotDTO;
import com.quotax.pojo.dto.ValidatedCallDTO;

/** Resolve a price once before reservation and persist the snapshot with the request. */
public interface PricingPolicy {
    // 读取指定路由当前的计价规则，供预占时保存价格快照。
    SnapshotDTO current(String routeCode);

    // 校验路由与业务参数，计算输入上界、输出上限及规范化请求指纹。
    ValidatedCallDTO validateAndNormalize(String routeCode, ParametersDTO parameters);

    // 根据价格快照和输入输出用量上限计算预占点数。
    long reserve(SnapshotDTO price, long inputUpperBound, long outputLimit);

    // 根据预占时保存的价格快照和可信回执计算实际费用。
    long calculateCharge(SnapshotDTO price, ReceiptDTO receipt);
}
