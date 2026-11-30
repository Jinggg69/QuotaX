package com.quotax.identity;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import com.quotax.web.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
class IdentityService {
    record IssuedKey(String id, String keyPrefix, String secret) {}

    private static final Pattern KEY_FORMAT = Pattern.compile("qx_[A-Za-z0-9_-]{43}");
    private final SecureRandom random = new SecureRandom();
    private final IdentityMapper mapper;

    IdentityService(IdentityMapper mapper) {
        this.mapper = mapper;
    }

    List<IdentityMapper.App> apps() {
        return mapper.apps();
    }

    IdentityMapper.App createApp(String name) {
        String id = UUID.randomUUID().toString();
        mapper.insertApp(id, name.strip());
        return mapper.app(id);
    }

    List<IdentityMapper.Key> keys(String appId) {
        requireApp(appId);
        return mapper.keys(appId);
    }

    IssuedKey issueKey(String appId) {
        requireApp(appId);
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String secret = "qx_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String prefix = secret.substring(0, 12);
        String id = UUID.randomUUID().toString();
        mapper.insertKey(id, appId, digest(secret), prefix);
        return new IssuedKey(id, prefix, secret);
    }

    void revokeKey(String appId, String id) {
        if (mapper.keyExists(appId, id) == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "KEY_NOT_FOUND", "应用内未找到该 Key");
        }
        mapper.revokeKey(appId, id);
    }

    String activeApplication(String secret) {
        if (!KEY_FORMAT.matcher(secret).matches()) {
            return null;
        }
        return mapper.activeApplication(digest(secret));
    }

    private void requireApp(String appId) {
        if (mapper.app(appId) == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "APP_NOT_FOUND", "未找到该应用");
        }
    }

    private static String digest(String secret) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
