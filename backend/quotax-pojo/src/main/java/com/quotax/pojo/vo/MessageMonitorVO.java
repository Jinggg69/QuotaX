package com.quotax.pojo.vo;

import java.time.Instant;
import java.util.List;

public record MessageMonitorVO(boolean enabled, String transport, Instant asOf, int pendingGraceSeconds,
                               MessageBacklogVO backlog, List<MessageFailureVO> failures, List<MessageDayVO> trend) {}
