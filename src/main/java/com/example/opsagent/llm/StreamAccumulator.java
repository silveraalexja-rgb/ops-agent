package com.example.opsagent.llm;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 把 SSE 流里一个个 delta 片段，拼回一个完整的 LlmResponse。
 *
 * <p>这是手写 LLM 客户端最容易写错的地方，值得单独一个类。
 * 流式返回时，模型不是一次性给你完整的 tool_calls，而是这样一片片挤出来：
 *
 * <pre>
 * data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1",
 *          "function":{"name":"getServer","arguments":""}}]}}]}
 * data: {"choices":[{"delta":{"tool_calls":[{"index":0,
 *          "function":{"arguments":"{\"host\""}}]}}]}
 * data: {"choices":[{"delta":{"tool_calls":[{"index":0,
 *          "function":{"arguments":":\"checkout-01\"}"}}]}}]}
 * </pre>
 *
 * 所以必须按 index 分组、按到达顺序拼接 id / name / arguments 三段。
 * 一旦漏了"拼接"这一步，你会拿到只有前半截的 JSON。
 */
public class StreamAccumulator {

    private final StringBuilder content = new StringBuilder();
    private final StringBuilder reasoning = new StringBuilder();
    /** key 是 index，TreeMap 保证输出顺序和模型给的顺序一致 */
    private final Map<Integer, ToolCallBuilder> toolCallBuilders = new TreeMap<>();
    private LlmUsage usage;
    private String finishReason;

    public void feedDelta(JsonNode delta, LlmStreamListener listener) {
        if (delta == null || delta.isMissingNode() || delta.isNull()) {
            return;
        }

        // 1) 正文
        JsonNode contentNode = delta.get("content");
        if (contentNode != null && !contentNode.isNull()) {
            String text = contentNode.asText();
            if (!text.isEmpty()) {
                content.append(text);
                listener.onTextDelta(text);
            }
        }

        // 2) 思维链（推理模型）
        JsonNode reasoningNode = delta.get("reasoning_content");
        if (reasoningNode != null && !reasoningNode.isNull()) {
            String text = reasoningNode.asText();
            if (!text.isEmpty()) {
                reasoning.append(text);
                listener.onReasoningDelta(text);
            }
        }

        // 3) 工具调用，按 index 拼接
        JsonNode toolCalls = delta.get("tool_calls");
        if (toolCalls != null && toolCalls.isArray()) {
            for (JsonNode tc : toolCalls) {
                int index = tc.path("index").asInt(0);//调用同一个工具两次，index不一样  
                ToolCallBuilder builder = toolCallBuilders.computeIfAbsent(index, k -> new ToolCallBuilder());

                if (tc.hasNonNull("id")) {
                    builder.id = tc.get("id").asText();
                }
                JsonNode function = tc.get("function");
                if (function != null) {
                    if (function.hasNonNull("name")) {
                        builder.name.append(function.get("name").asText());
                    }
                    if (function.hasNonNull("arguments")) {
                        builder.arguments.append(function.get("arguments").asText());
                    }
                }
            }
        }
    }

    /** include_usage 打开后，最后一片会带 usage，且 choices 为空数组 */
    public void feedUsage(JsonNode usageNode) {
        if (usageNode == null || usageNode.isNull()) {
            return;
        }
        this.usage = new LlmUsage(
                usageNode.path("prompt_tokens").asInt(0),
                usageNode.path("completion_tokens").asInt(0),
                usageNode.path("total_tokens").asInt(0));
    }

    public void setFinishReason(String finishReason) {
        if (finishReason != null && !finishReason.isBlank()) {
            this.finishReason = finishReason;
        }
    }

    public LlmResponse toResponse() {
        List<ToolCall> toolCalls = new ArrayList<>();
        for (Map.Entry<Integer, ToolCallBuilder> e : toolCallBuilders.entrySet()) {
            ToolCallBuilder b = e.getValue();
            toolCalls.add(ToolCall.builder()
                    .id(b.id == null ? "call_" + e.getKey() : b.id)
                    .name(b.name.toString())
                    .arguments(b.arguments.isEmpty() ? "{}" : b.arguments.toString())
                    .build());
        }
        return LlmResponse.builder()
                .content(content.toString())
                .reasoning(reasoning.toString())
                .toolCalls(toolCalls)
                .usage(usage)
                .finishReason(finishReason)
                .build();
    }

    private static class ToolCallBuilder {
        private String id;
        private final StringBuilder name = new StringBuilder();
        private final StringBuilder arguments = new StringBuilder();
    }
}
