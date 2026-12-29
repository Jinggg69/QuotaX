package com.quotax.pojo.vo;

import java.time.Instant;

public record MessageBacklogVO(long pending, long processing, long overdue, Instant oldestAt) {}
