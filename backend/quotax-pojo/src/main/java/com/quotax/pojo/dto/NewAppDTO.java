package com.quotax.pojo.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record NewAppDTO(@NotBlank @Size(max = 100) String name) {}
