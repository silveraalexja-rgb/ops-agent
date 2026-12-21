package com.example.opsagent.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 这个测试专门守着一个地方：<b>流式 tool_calls 的分片拼接</b>。
 *
 * <p>这是整个项目最容易写出 bug、又最难靠"跑一下看看"发现的地方 ——
 * 拼接逻辑错了，往往不是抛异常，而是拿到一个只有半截的 JSON，
 * 然后在工具执行时才莫名其妙地失败。
 *
 * <p>所以它必须有单元测试：喂三段伪造的 delta，断言拼出来的结果是完整且可解析的。
 */
class StreamAccumulatorTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("三段碎片应该拼成一个完整的工具调用")
    void shouldAssembleFragmentedToolCall() {
        StreamAccumulator accumulator = new StreamAccumulator();

        // 模拟真实流：第一片带 id 和 name，后两片只带 arguments 的碎片
        accumulator.feedDelta(toolCallDelta(0, "call_1", "getServerStatus", ""), LlmStreamListener.NOOP);
        accumulator.feedDelta(toolCallDelta(0, null, null, "{\"host\""), LlmStreamListener.NOOP);
        accumulator.feedDelta(toolCallDelta(0, null, null, ":\"checkout-01\"}"), LlmStreamListener.NOOP);

        LlmResponse response = accumulator.toResponse();

        assertEquals(1, response.toolCallsOrEmpty().size());
        ToolCall call = response.getToolCalls().get(0);
        assertEquals("call_1", call.getId());
        assertEquals("getServerStatus", call.getName());
        assertEquals("{\"host\":\"checkout-01\"}", call.getArguments());

        // 断言拼出来的是合法 JSON —— 这才是模型/工具真正需要的
        assertTrue(call.getArguments().startsWith("{") && call.getArguments().endsWith("}"));
        assertNotNull(readTree(call.getArguments()));
    }

    @Test
    @DisplayName("多个工具调用要按 index 排序，不能乱序")
    void shouldKeepToolCallsInIndexOrder() {
        StreamAccumulator accumulator = new StreamAccumulator();

        // 故意让 index=1 先到
        accumulator.feedDelta(toolCallDelta(1, "call_b", "searchRunbook", "{\"keyword\":\"CPU\"}"), LlmStreamListener.NOOP);
        accumulator.feedDelta(toolCallDelta(0, "call_a", "getServerStatus", "{\"host\":\"checkout-01\"}"), LlmStreamListener.NOOP);

        List<ToolCall> calls = accumulator.toResponse().getToolCalls();

        assertEquals(2, calls.size());
        assertEquals("call_a", calls.get(0).getName().equals("getServerStatus") ? "call_a" : "wrong");
        assertEquals("getServerStatus", calls.get(0).getName());
        assertEquals("searchRunbook", calls.get(1).getName());
    }

    @Test
    @DisplayName("正文增量要逐片回调给监听器，并汇总成完整 content")
    void shouldStreamTextDeltas() {
        StreamAccumulator accumulator = new StreamAccumulator();
        List<String> received = new ArrayList<>();

        accumulator.feedDelta(textDelta("CPU "), received::add);
        accumulator.feedDelta(textDelta("使用率 "), received::add);
        accumulator.feedDelta(textDelta("92%"), received::add);

        assertEquals(List.of("CPU ", "使用率 ", "92%"), received);
        assertEquals("CPU 使用率 92%", accumulator.toResponse().getContent());
    }

    @Test
    @DisplayName("usage 出现在只带 usage 的分片里，也要能拿到")
    void shouldCaptureUsage() {
        StreamAccumulator accumulator = new StreamAccumulator();

        ObjectNode usage = objectMapper.createObjectNode();
        usage.put("prompt_tokens", 1860);
        usage.put("completion_tokens", 275);
        usage.put("total_tokens", 2135);
        accumulator.feedUsage(usage);

        LlmUsage result = accumulator.toResponse().getUsage();
        assertNotNull(result);
        assertEquals(1860, result.getPromptTokens());
        assertEquals(2135, result.getTotalTokens());
    }

    // ------------------------------------------------------------------
    // 构造 delta 的辅助方法，比手写一长串转义 JSON 好读得多
    // ------------------------------------------------------------------

    private JsonNode toolCallDelta(int index, String id, String name, String argumentsFragment) {
        ObjectNode root = objectMapper.createObjectNode();
        ObjectNode delta = root.putArray("choices").addObject().putObject("delta");
        ObjectNode call = delta.putArray("tool_calls").addObject();
        call.put("index", index);
        if (id != null) {
            call.put("id", id);
        }
        ObjectNode function = call.putObject("function");
        if (name != null) {
            function.put("name", name);
        }
        if (argumentsFragment != null) {
            function.put("arguments", argumentsFragment);
        }
        return delta;
    }

    private JsonNode textDelta(String text) {
        ObjectNode root = objectMapper.createObjectNode();
        return root.putArray("choices").addObject().putObject("delta").put("content", text);
    }

    private JsonNode readTree(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }
}
