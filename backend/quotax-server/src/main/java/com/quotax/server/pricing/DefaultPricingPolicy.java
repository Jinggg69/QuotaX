package com.quotax.server.pricing;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.quotax.common.ApiErrorCodes;
import com.quotax.common.GatewayConstants;
import com.quotax.pojo.dto.ParametersDTO;
import com.quotax.pojo.dto.ReceiptDTO;
import com.quotax.pojo.dto.SnapshotDTO;
import com.quotax.pojo.dto.ValidatedCallDTO;
import com.quotax.server.web.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
public class DefaultPricingPolicy implements PricingPolicy {
    private final Map<String, SnapshotDTO> snapshots = new ConcurrentHashMap<>();

    // 初始化首版内置路由的默认计价快照。
    public DefaultPricingPolicy() {
        resetDefaults();
    }

    // 读取指定路由当前的计价快照，未知路由返回 404。
    @Override
    public SnapshotDTO current(String routeCode) {
        if (routeCode == null) {
            throw routeNotFound();
        }
        SnapshotDTO snapshot = snapshots.get(routeCode);
        if (snapshot == null) {
            throw routeNotFound();
        }
        return snapshot;
    }

    // 校验路由和请求参数，估算输入上界并生成规范化请求指纹。
    @Override
    public ValidatedCallDTO validateAndNormalize(String routeCode, ParametersDTO parameters) {
        current(routeCode);
        if (parameters == null || parameters.text() == null) {
            throw invalidRequest("请求正文 text 不能为空");
        }
        String normalizedText = parameters.text().strip();
        if (normalizedText.isEmpty()) {
            throw invalidRequest("请求正文 text 不能为空白");
        }
        int codePoints = normalizedText.codePointCount(0, normalizedText.length());
        Integer maxOutputTokens = parameters.maxOutputTokens();

        long inputUpperBound;
        long outputLimit;
        if (GatewayConstants.ROUTE_SUMMARY.equals(routeCode)) {
            if (codePoints > GatewayConstants.SUMMARY_MAX_TEXT_LENGTH) {
                throw invalidRequest("摘要正文长度超过上限");
            }
            if (maxOutputTokens == null || maxOutputTokens < 1
                    || maxOutputTokens > GatewayConstants.SUMMARY_MAX_OUTPUT_TOKENS) {
                throw invalidRequest("摘要路由的 maxOutputTokens 必须是 1 到 "
                        + GatewayConstants.SUMMARY_MAX_OUTPUT_TOKENS + " 之间的整数");
            }
            inputUpperBound = codePoints;
            outputLimit = maxOutputTokens;
        } else if (GatewayConstants.ROUTE_CLASSIFY.equals(routeCode)) {
            if (codePoints > GatewayConstants.CLASSIFY_MAX_TEXT_LENGTH) {
                throw invalidRequest("分类正文长度超过上限");
            }
            if (maxOutputTokens != null) {
                throw invalidRequest("按次分类路由不支持传入 maxOutputTokens");
            }
            inputUpperBound = 0L;
            outputLimit = 0L;
        } else {
            throw routeNotFound();
        }

        String fingerprint = fingerprint(routeCode, normalizedText, maxOutputTokens);
        return new ValidatedCallDTO(routeCode, normalizedText, maxOutputTokens,
                inputUpperBound, outputLimit, fingerprint);
    }

    // 根据价格快照与用量上界计算预占点数，并检查整数溢出。
    @Override
    public long reserve(SnapshotDTO price, long inputUpperBound, long outputLimit) {
        if (price == null || inputUpperBound < 0 || outputLimit < 0) {
            throw invalidRequest("无效的计价快照或用量上限");
        }
        if (price.mode() == SnapshotDTO.Mode.PER_CALL) {
            if (price.fixedPoints() < 0) {
                throw invalidRequest("按次单价不能为负数");
            }
            return price.fixedPoints();
        }
        try {
            long inputCost = Math.multiplyExact(inputUpperBound, price.pointsPerInputToken());
            long outputCost = Math.multiplyExact(outputLimit, price.pointsPerOutputToken());
            long total = Math.addExact(inputCost, outputCost);
            if (total < 0) {
                throw invalidRequest("计算出的预占点数不能为负数");
            }
            return total;
        } catch (ArithmeticException e) {
            throw new ApiException(HttpStatus.CONFLICT, ApiErrorCodes.QUOTA_LIMIT_EXCEEDED, "预占点数超出整数上限");
        }
    }

    // 根据预占时的价格快照与可信回执计算实扣点数。
    @Override
    public long calculateCharge(SnapshotDTO price, ReceiptDTO receipt) {
        if (price == null || receipt == null) {
            throw new IllegalArgumentException("计价快照和回执不能为空");
        }
        if (price.mode() == SnapshotDTO.Mode.PER_CALL) {
            if (price.fixedPoints() < 0) {
                throw new IllegalArgumentException("按次单价不能为负数");
            }
            return price.fixedPoints();
        }
        Long inputTokens = receipt.inputTokens();
        Long outputTokens = receipt.outputTokens();
        if (inputTokens == null || outputTokens == null || inputTokens < 0 || outputTokens < 0) {
            throw new IllegalArgumentException("按 Token 计费回执缺少非负的输入输出用量");
        }
        long inputCost = Math.multiplyExact(inputTokens, price.pointsPerInputToken());
        long outputCost = Math.multiplyExact(outputTokens, price.pointsPerOutputToken());
        long total = Math.addExact(inputCost, outputCost);
        if (total < 0) {
            throw new IllegalArgumentException("实扣点数不能为负数");
        }
        return total;
    }

    // 更新指定路由的当前价格快照，用于调价及测试验证价格隔离。
    public void updateSnapshot(String routeCode, SnapshotDTO snapshot) {
        snapshots.put(routeCode, snapshot);
    }

    // 恢复首版内置路由的默认价格快照。
    public void resetDefaults() {
        snapshots.clear();
        snapshots.put(GatewayConstants.ROUTE_SUMMARY, new SnapshotDTO(
                GatewayConstants.SUMMARY_PRICING_VERSION,
                SnapshotDTO.Mode.TOKEN,
                0L,
                GatewayConstants.SUMMARY_POINTS_PER_INPUT_TOKEN,
                GatewayConstants.SUMMARY_POINTS_PER_OUTPUT_TOKEN));
        snapshots.put(GatewayConstants.ROUTE_CLASSIFY, new SnapshotDTO(
                GatewayConstants.CLASSIFY_PRICING_VERSION,
                SnapshotDTO.Mode.PER_CALL,
                GatewayConstants.CLASSIFY_FIXED_POINTS,
                0L,
                0L));
    }

    // 构造路由不存在异常。
    private static ApiException routeNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, ApiErrorCodes.ROUTE_NOT_FOUND, "未找到该调用路由");
    }

    // 构造请求参数无效异常。
    private static ApiException invalidRequest(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, ApiErrorCodes.INVALID_REQUEST, message);
    }

    // 对规范化后的路由和业务参数计算 SHA-256 指纹。
    private static String fingerprint(String routeCode, String normalizedText, Integer maxOutputTokens) {
        String canonical = routeCode + "\u0000" + normalizedText + "\u0000"
                + (maxOutputTokens == null ? "" : maxOutputTokens);
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
