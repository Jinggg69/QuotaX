package com.quotax.pojo.vo;

import java.util.List;

public record DifferenceVO(String id, String rule, String status, String expected, String actual, List<String> evidenceIds) {}
