package com.quotax.pojo.dto;

import com.quotax.pojo.entity.GatewayCallEntity;

public record ReservationResultDTO(GatewayCallEntity call, boolean created) {}
