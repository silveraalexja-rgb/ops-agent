package com.example.opsagent.agent;

import com.example.opsagent.llm.LlmUsage;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 推给前端的一个事件。
 *
 * <p>为什么要定义"事件"而不是直接推文本：
 * 前端需要知道"这是模型在思考""这是要调工具了""这是工具结果"，
 * 才能渲染成不同的卡片。只推纯文本的话，前端无法区分。
 *
 * <p>事件类型：
 * <ul>
 *   <li>step       —— 第 N 步开始</li>
 *   <li>tool_call  —— 模型决定调用某工具</li>
 *   <li>tool_result—— 工具执行完成</li>
 *   <li>delta      —— 正文增量（打字机效果）</li>
 *   <li>done       —— 全部结束</li>
 *   <li>error      —— 出错</li>
 * </ul>
 */
public record AgentEvent(String type, Map<String, Object> data) {

    public static AgentEvent step(int step, int maxSteps, String message) {
        return new AgentEvent("step", map(
                "step", step,
                "maxSteps", maxSteps,
                "message", message));
    }

    public static AgentEvent toolCall(String callId, String name, String arguments) {
        return new AgentEvent("tool_call", map(
                "callId", callId,
                "name", name,
                "arguments", arguments));
    }

    public static AgentEvent toolResult(String callId, String name, boolean success, long costMs, String output) {
        return new AgentEvent("tool_result", map(
                "callId", callId,
                "name", name,
                "success", success,
                "costMs", costMs,
                "output", output));
    }

    public static AgentEvent delta(String text) {
        return new AgentEvent("delta", map("text", text));
    }

    public static AgentEvent done(String content, boolean cancelled, LlmUsage usage) {
        int prompt = usage == null ? 0 : usage.getPromptTokens();
        int completion = usage == null ? 0 : usage.getCompletionTokens();
        int total = usage == null ? 0 : usage.getTotalTokens();
        return new AgentEvent("done", map(
                "content", content == null ? "" : content,
                "cancelled", cancelled,
                "promptTokens", prompt,
                "completionTokens", completion,
                "totalTokens", total));
    }

    public static AgentEvent error(String message) {
        return new AgentEvent("error", map("message", message));
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            map.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return map;
    }
}
