package com.quotax.pojo.vo;

import java.util.List;

public record MessagePageVO(boolean enabled, String transport, int maxAttempts, long total, long failed,
                            int page, int pageSize, List<MessageVO> records) {}
