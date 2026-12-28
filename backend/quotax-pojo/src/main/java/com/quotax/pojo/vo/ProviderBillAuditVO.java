package com.quotax.pojo.vo;

import java.time.LocalDate;
import java.util.List;

public record ProviderBillAuditVO(LocalDate startDate, LocalDate endDate, int usageDays, int importedDays,
                                  List<ProviderBillIssueVO> issues) {}
