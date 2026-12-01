package com.quotax.pojo.vo;

import java.time.Instant;

public record KeyVO(String id, String keyPrefix, Instant createdAt, Instant revokedAt) {}
