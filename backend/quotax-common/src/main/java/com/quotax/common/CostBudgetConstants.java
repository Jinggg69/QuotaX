package com.quotax.common;

public final class CostBudgetConstants {
    public static final String PATH = "/cost-budget";
    public static final String CHECK = "/check";
    public static final String HISTORY = "/history";
    public static final String EXECUTION = "/execution";
    public static final String ALERTS = "/alerts";
    public static final String COUNT = ALERTS + "/unread-count";
    public static final String DETAIL = ALERTS + "/{id}";
    public static final String ACK = DETAIL + "/ack";
    public static final String RESOLVE = DETAIL + "/resolve";
    public static final int MAX_NOTE = 500;
    public static final int PAGE_SIZE = 20;
    public static final int ESTIMATE_DAYS = 7;
    public static final int CONFIRMATION_DAYS = ProviderBillConstants.MAX_DAYS;
    public static final int REPORT_DAYS = Math.min(ModelCostConstants.ANALYSIS_MAX_DAYS, CONFIRMATION_DAYS);
    public static final String AMOUNT = "(0|[1-9][0-9]{0,25})([.][0-9]{1,12})?";
    public static final int LIMIT_PERCENT = 100;

    public enum Basis { ESTIMATED, CONFIRMED }
    public enum Level { WARNING, LIMIT }
    public enum Dimension { APPLICATION, MODEL }

    // 禁止实例化成本预算常量类。
    private CostBudgetConstants() {}
}
