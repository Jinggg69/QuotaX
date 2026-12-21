package com.quotax.common;

import java.time.LocalDate;
import java.util.Set;

public final class ModelCostConstants {
    public static final String PATH = "/model-costs";
    public static final String ANALYSIS_PATH = "/analysis";
    public static final int ANALYSIS_MAX_DAYS = 90;
    public static final int APPLICATION_RANK_LIMIT = 10;
    public static final String PEAK = "PEAK";
    public static final String OFF_PEAK = "OFF_PEAK";
    public static final int PAGE_SIZE = 25;
    public static final String RATE_PATTERN = "(0|[1-9][0-9]{0,5})([.][0-9]{1,6})?";

    // 国办发明电〔2026〕10号放假区间，周末即使调休上班仍按空闲价估算。
    public static final int LAST_CALENDAR_YEAR = 2027;
    public static final Set<LocalDate> HOLIDAYS = Set.of(
            LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 2), LocalDate.of(2027, 1, 3),
            LocalDate.of(2027, 2, 5), LocalDate.of(2027, 2, 6), LocalDate.of(2027, 2, 7),
            LocalDate.of(2027, 2, 8), LocalDate.of(2027, 2, 9), LocalDate.of(2027, 2, 10),
            LocalDate.of(2027, 2, 11), LocalDate.of(2027, 2, 12), LocalDate.of(2027, 2, 13),
            LocalDate.of(2027, 4, 3), LocalDate.of(2027, 4, 4), LocalDate.of(2027, 4, 5),
            LocalDate.of(2027, 5, 1), LocalDate.of(2027, 5, 2), LocalDate.of(2027, 5, 3),
            LocalDate.of(2027, 5, 4), LocalDate.of(2027, 5, 5), LocalDate.of(2027, 6, 9),
            LocalDate.of(2027, 9, 15), LocalDate.of(2027, 10, 1), LocalDate.of(2027, 10, 2),
            LocalDate.of(2027, 10, 3), LocalDate.of(2027, 10, 4), LocalDate.of(2027, 10, 5),
            LocalDate.of(2027, 10, 6), LocalDate.of(2027, 10, 7));

    // 禁止实例化模型成本常量类。
    private ModelCostConstants() {}
}
