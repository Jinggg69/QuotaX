package com.quotax.pojo.dto;

import java.time.Instant;

public record QuotaMutationDTO(String ledgerId, Instant bookedAt) {}
