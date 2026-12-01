package com.quotax.pojo.vo;

import java.time.Instant;

public record UsageVO(String appId, String routeCode, Instant calledAt, CallVO call) {}
