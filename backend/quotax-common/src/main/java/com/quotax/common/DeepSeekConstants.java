package com.quotax.common;

import java.util.List;

public final class DeepSeekConstants {
    public static final String DEFAULT_MODEL = "deepseek-flash";
    public static final String CHAT_ENDPOINT = "https://api.deepseek.com/chat/completions";
    public static final List<String> MODELS = List.of(DEFAULT_MODEL, "deepseek-v4-pro");
    public static final int CLASSIFY_OUTPUT_LIMIT = 32;
    public static final List<String> LABELS = List.of("SUPPORT_TICKET", "MEETING_NOTES", "BILLING", "GENERAL");
    public static final String SUMMARY_PROMPT = "请用简洁的中文概括用户文本，保留关键信息，只输出摘要。";
    public static final String CLASSIFY_PROMPT = "请将用户文本归类为客服工单、会议纪要、账单费用或其他。"
            + "仅输出下列对应标签之一：" + String.join("、", LABELS);
    // 为角色标记和消息分隔符预留的估算余量，实际用量仍以回执为准。
    public static final int MESSAGE_OVERHEAD_TOKENS = 64;

    // 禁止实例化模型协议常量类。
    private DeepSeekConstants() {}
}
