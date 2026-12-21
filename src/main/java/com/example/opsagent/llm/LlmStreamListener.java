package com.example.opsagent.llm;

/**
 * 流式回调：模型每吐一小段，就回调一次。
 *
 * <p>为什么要流式：一次回答可能要 5~10 秒，非流式用户会盯着空白页等待。
 * 流式让第一个字 300ms 内就能出现，体验差距是数量级的。
 *
 * <p>这里只做"往下传"，不关心最终落到 SSE 还是 WebSocket，
 * 由上层 AgentLoop 决定怎么转发。
 */
public interface LlmStreamListener {

    LlmStreamListener NOOP = delta -> { };

    /** 正文增量 */
    void onTextDelta(String delta);

    /** 思维链增量（推理模型才有），默认忽略 */
    default void onReasoningDelta(String delta) {
    }
}
