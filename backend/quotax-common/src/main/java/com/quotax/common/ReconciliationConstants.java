package com.quotax.common;

public final class ReconciliationConstants {
    public static final String STATUS_OPEN = "OPEN";
    public static final String STATUS_RESOLVED = "RESOLVED";

    public static final String RULE_OVER_CAP_CHARGE = "OVER_CAP_CHARGE";
    public static final String RULE_OVERDUE_PENDING_REVIEW = "OVERDUE_PENDING_REVIEW";
    public static final String RULE_RECEIPT_CALL_MISMATCH = "RECEIPT_CALL_MISMATCH";
    public static final String RULE_CALL_LEDGER_MISMATCH = "CALL_LEDGER_MISMATCH";
    public static final String RULE_STATEMENT_LEDGER_MISMATCH = "STATEMENT_LEDGER_MISMATCH";

    public static final long SCAN_FIXED_DELAY_MS = 60_000L;
    public static final int DIFF_MAX_ROWS = 200;
    public static final int STATEMENT_EVIDENCE_LIMIT = 20;

    // 禁止实例化对账常量类。
    private ReconciliationConstants() {}
}
