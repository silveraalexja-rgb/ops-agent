package com.example.opsagent.llm;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 一条对话消息。字段刻意和 OpenAI 的 message 结构一一对应：
 *
 * <pre>
 * {"role":"system",    "content":"..."}
 * {"role":"user",      "content":"..."}
 * {"role":"assistant", "content":"...", "tool_calls":[{"id":"call_1","type":"function",
 *                                        "function":{"name":"x","arguments":"{\"a\":1}"}}]}
 * {"role":"tool",      "tool_call_id":"call_1", "content":"工具返回的字符串"}
 * </pre>
 *
 * <p>注意 arguments 是<b>字符串</b>而不是对象 —— 模型返回的就是一段 JSON 文本，
 * 很多新手在这里直接用对象接收，然后序列化/反序列化对不上。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatMsg {

    private String role;
    private String content;
    /** 仅 assistant 角色可能非空：这一轮模型决定要调用哪些工具 */
    private List<ToolCall> toolCalls;
    /** 仅 tool 角色非空：这条结果回答的是哪一次工具调用 */
    private String toolCallId;

    public static ChatMsg system(String content) {
        return ChatMsg.builder().role("system").content(content).build();
    }

    public static ChatMsg user(String content) {
        return ChatMsg.builder().role("user").content(content).build();
    }

    public static ChatMsg assistant(String content, List<ToolCall> toolCalls) {
        return ChatMsg.builder().role("assistant").content(content).toolCalls(toolCalls).build();
    }

    public static ChatMsg tool(String toolCallId, String content) {
        return ChatMsg.builder().role("tool").toolCallId(toolCallId).content(content).build();
    }

    public boolean isTool() {
        return "tool".equals(role);
    }
}
