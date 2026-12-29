package com.quotax.pojo.vo;

import java.time.LocalDate;

public record MessageDayVO(LocalDate date, long sent, long failed, long unfinished) {}
