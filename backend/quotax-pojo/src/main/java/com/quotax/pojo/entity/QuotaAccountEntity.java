package com.quotax.pojo.entity;

public record QuotaAccountEntity(int id, long available, long held, long version) {}
