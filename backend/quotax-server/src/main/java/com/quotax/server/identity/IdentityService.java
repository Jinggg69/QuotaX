package com.quotax.server.identity;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import com.quotax.common.ApiErrorCodes;
import com.quotax.common.SecurityConstants;
import com.quotax.pojo.entity.ApplicationEntity;
import com.quotax.pojo.vo.AppVO;
import com.quotax.pojo.vo.IssuedKeyVO;
import com.quotax.pojo.vo.KeyVO;
import com.quotax.server.web.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class IdentityService {
    private final SecureRandom random = new SecureRandom();
    private final IdentityMapper mapper;

    // 注入应用和 API Key 的数据库访问接口。
    IdentityService(IdentityMapper mapper) {
        this.mapper = mapper;
    }

    // 查询已登记的调用应用。
    List<AppVO> apps() {
        return mapper.apps().stream().map(IdentityService::toApp).toList();
    }

    // 生成应用编号，保存去除首尾空白的名称并返回应用记录。
    AppVO createApp(String name) {
        String id = UUID.randomUUID().toString();
        mapper.insertApp(id, name.strip());
        return toApp(mapper.app(id));
    }

    // 确认应用存在后查询其 Key 的前缀和状态。
    List<KeyVO> keys(String appId) {
        requireApp(appId);
        return mapper.keys(appId).stream()
                .map(key -> new KeyVO(key.id(), key.keyPrefix(), key.createdAt(), key.revokedAt()))
                .toList();
    }

    // 为指定应用生成随机 Key，保存摘要并在签发时返回明文。
    IssuedKeyVO issueKey(String appId) {
        requireApp(appId);
        byte[] bytes = new byte[SecurityConstants.API_KEY_RANDOM_BYTES];
        random.nextBytes(bytes);
        String secret = SecurityConstants.API_KEY_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String prefix = secret.substring(0, SecurityConstants.API_KEY_DISPLAY_PREFIX_LENGTH);
        String id = UUID.randomUUID().toString();
        mapper.insertKey(id, appId, digest(secret), prefix);
        return new IssuedKeyVO(id, prefix, secret);
    }

    // 确认 Key 属于指定应用并将其吊销。
    void revokeKey(String appId, String id) {
        if (mapper.keyExists(appId, id) == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, ApiErrorCodes.KEY_NOT_FOUND, "应用内未找到该 Key");
        }
        mapper.revokeKey(appId, id);
    }

    // 验证 Key 格式并按摘要查找未吊销 Key 所属的应用。
    String activeApplication(String secret) {
        if (!SecurityConstants.API_KEY_FORMAT.matcher(secret).matches()) {
            return null;
        }
        return mapper.activeApplication(digest(secret));
    }

    // 确认指定应用存在，缺失时返回应用不存在错误。
    public void requireApp(String appId) {
        if (mapper.app(appId) == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, ApiErrorCodes.APP_NOT_FOUND, "未找到该应用");
        }
    }

    // 将数据库应用记录转换成管理台使用的应用信息。
    private static AppVO toApp(ApplicationEntity app) {
        return new AppVO(app.id(), app.name(), app.createdAt());
    }

    // 计算 Key 明文的 SHA-256 摘要并转换成十六进制字符串。
    private static String digest(String secret) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
