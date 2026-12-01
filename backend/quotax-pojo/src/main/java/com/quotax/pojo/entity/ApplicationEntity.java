package com.quotax.pojo.entity;

import java.time.Instant;

public record ApplicationEntity(String id, String name, Instant createdAt) {}
