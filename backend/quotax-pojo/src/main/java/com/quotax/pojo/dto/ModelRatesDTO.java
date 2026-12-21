package com.quotax.pojo.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

public record ModelRatesDTO(LocalDate version, String period, BigDecimal hit, BigDecimal miss,
                            BigDecimal output, String source) {}
