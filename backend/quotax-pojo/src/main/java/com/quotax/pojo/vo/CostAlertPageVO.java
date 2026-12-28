package com.quotax.pojo.vo;

import java.util.List;

public record CostAlertPageVO(long total, long unread, long unresolved, int page, int pageSize,
                              List<CostAlertVO> records, long globalUnread) {}
