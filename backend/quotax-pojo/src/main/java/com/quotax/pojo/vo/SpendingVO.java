package com.quotax.pojo.vo;

import java.time.LocalDate;

public record SpendingVO(LocalDate bookDay, String appId, String chargedPoints) {}
