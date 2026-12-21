package com.quotax.pojo.vo;

import java.util.List;

public record DeepSeekResponseVO(
        String id, String model, List<DeepSeekChoiceVO> choices, DeepSeekUsageVO usage, Object created) {}
