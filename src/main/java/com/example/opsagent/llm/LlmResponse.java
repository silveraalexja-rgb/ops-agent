package com.example.opsagent.llm;

import lombok.Builder;
import lombok.Data;

import java.util.Collections;
import java.util.List;

/**
 * 一次模型调用的输出。
 *
 * <p>只有两种形态，Agent 主循环就是围着它转：
 * <ul>
 *   <li>toolCalls 非空 —— 模型要调工具，执行完把结果塞回消息列表再来一轮；</li>
 *   <li>toolCalls 为空 —— 模型给出最终回答，循环结束。</li>
 * </ul>
 */
@Data
@Builder
public class LlmResponse {

    private String content;

    /** deepseek-reasoner 这类推理模型的思维链，普通模型为空 */
    private String reasoning;

    private List<ToolCall> toolCalls;

    private LlmUsage usage;

    /** stop / tool_calls / length */
    private String finishReason;

    public boolean hasToolCalls() {
        return toolCalls != null && !toolCalls.isEmpty();
    }

    public List<ToolCall> toolCallsOrEmpty() {
        return toolCalls == null ? Collections.emptyList() : toolCalls;
    }
}
