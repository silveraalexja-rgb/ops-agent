package com.example.opsagent.llm;

import java.util.List;

/**
 * 假模型：不联网、不要 Key，按脚本返回工具调用。
 *
 * <p>它用于在没有 API Key 的情况下
 * 把「主循环 -> 工具调度 -> SSE 推送 -> 前端打字机」整条链路跑通。
 *
 * <p>它的决策逻辑非常简单：<b>数一下消息里有几条 tool 消息</b>，
 * 就知道现在该干嘛了。
 *
 * <pre>
 * 0 条 -> 调 getServerStatus
 * 1 条 -> 同时调 querySlowLogs 和 searchRunbook（演示并行）
 * 2 条以上 -> 给出最终结论
 * </pre>
 *
 * <p>等你看懂主循环之后，把 agent.llm.provider 改成 openai，
 * 换成真模型，你会发现 AgentLoop 一行都不用改 —— 这就是接口的价值。
 */
public class MockLlmClient implements LlmClient {

    @Override
    public String name() {
        return "mock";
    }

    @Override
    public LlmResponse chat(LlmRequest request, LlmStreamListener listener) {
        sleep(120);   // 模拟网络延迟，让前端看起来更像真的

        long toolRounds = request.getMessages().stream().filter(ChatMsg::isTool).count();

        if (toolRounds == 0) {
            return LlmResponse.builder()
                    .toolCalls(List.of(toolCall("call_mock_1", "getServerStatus",
                            "{\"host\":\"checkout-01\"}")))
                    .finishReason("tool_calls")
                    .build();
        }

        if (toolRounds == 1) {
            // 注意：这两个工具之间没有依赖，正好用来演示并行执行
            return LlmResponse.builder()
                    .toolCalls(List.of(
                            toolCall("call_mock_2", "querySlowLogs",
                                    "{\"host\":\"checkout-01\",\"minutes\":30}"),
                            toolCall("call_mock_3", "searchRunbook",
                                    "{\"keyword\":\"CPU\"}")))
                    .finishReason("tool_calls")
                    .build();
        }

        String answer = buildFinalAnswer();
        streamText(answer, listener);
        return LlmResponse.builder()
                .content(answer)
                .toolCalls(List.of())
                .usage(new LlmUsage(1860, 275, 2135))
                .finishReason("stop")
                .build();
    }

    private ToolCall toolCall(String id, String name, String arguments) {
        return ToolCall.builder().id(id).name(name).arguments(arguments).build();
    }

    private String buildFinalAnswer() {
        return """
                排查完成，结论如下：

                **1. 现状**
                - checkout-01 当前 CPU 92%、内存 78%、磁盘 61%，状态 DEGRADED。
                - 近 30 分钟共 3 条慢 SQL，最慢 4820ms，是一条 `ORDER BY create_time DESC LIMIT 20` 的分页查询。

                **2. 根因判断**
                CPU 与慢查询同步上涨，符合「未走索引的大表扫描」特征：t_order 按 user_id + status 过滤后排序，很可能缺少联合索引，导致每次查询都要回表 + filesort。

                **3. 建议动作**
                1) 先对 `t_order(user_id, status, create_time)` 建联合索引，用 EXPLAIN 验证是否走到；
                2) 治理期间对 checkout-01 限流，避免连接池被慢查询占满；
                3) 观察 10 分钟，CPU 回落即可收工；
                4) 不要直接重启 —— 重启会掩盖问题，流量还会打到其它实例。

                （当前使用 Mock 模型，以上内容是预设脚本。配置 DEEPSEEK_API_KEY 并把 agent.llm.provider 改成 openai，就能得到真实的模型推理。）
                """;
    }

    /** 按小块往外吐，模拟流式输出 */
    private void streamText(String text, LlmStreamListener listener) {
        int chunk = 12;
        for (int i = 0; i < text.length(); i += chunk) {
            listener.onTextDelta(text.substring(i, Math.min(text.length(), i + chunk)));
            sleep(12);
        }
    }

    private void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
