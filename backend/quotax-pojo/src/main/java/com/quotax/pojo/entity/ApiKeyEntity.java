package com.quotax.pojo.entity;

import java.time.Instant;

public record ApiKeyEntity(String id, String keyPrefix, Instant createdAt, Instant revokedAt) {}
