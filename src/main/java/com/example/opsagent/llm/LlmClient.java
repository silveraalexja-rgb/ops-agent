package com.example.opsagent.llm;

/**
 * 模型客户端。整个项目只依赖这一个接口。
 *
 * <p>抽这个接口的价值不在"以后可能换厂商"，而在于：
 * 你可以在没有 API Key、没有网的情况下，用 MockLlmClient 把 Agent 主循环、
 * 工具调度、SSE 推送全部跑通，只花 0 秒钟和 0 分钱。
 * 把不确定的外部依赖挡在接口后面，这样主循环可以脱离真实模型独立测试。
 */
public interface LlmClient {

    /**
     * 发起一次对话。实现必须支持流式回调。
     *
     * @param request  消息列表 + 可用工具描述
     * @param listener 文本增量回调，实现里每收到一片就调一次
     * @return 本次调用的完整结果（正文 + 工具调用 + token 用量）
     */
    LlmResponse chat(LlmRequest request, LlmStreamListener listener);

    /** 标识，用于日志和 /api/tools 里展示当前用的是哪个实现 */
    String name();
}
