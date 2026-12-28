package com.quotax.pojo.vo;

import java.time.LocalDate;
import java.util.List;

import com.quotax.common.ProviderBillConstants.AuditIssue;

public record ProviderBillIssueVO(LocalDate date, AuditIssue issue, Integer version, long settled, long pending,
                                  List<String> models) {}
