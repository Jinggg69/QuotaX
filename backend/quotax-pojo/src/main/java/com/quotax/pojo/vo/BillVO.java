package com.quotax.pojo.vo;

import java.time.LocalDate;
import java.util.List;

public record BillVO(LocalDate bookDay, String status, String chargedPoints, List<AppTotalVO> applications) {}
