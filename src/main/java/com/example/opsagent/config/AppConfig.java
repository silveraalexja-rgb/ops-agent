package com.example.opsagent.config;

import com.example.opsagent.llm.LlmClient;
import com.example.opsagent.llm.MockLlmClient;
import com.example.opsagent.llm.OpenAiCompatibleClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 装配两个关键 bean：
 * 1. 虚拟线程池 —— 用来跑工具调用和 Agent 主循环；
 * 2. LlmClient   —— 按配置在 mock / 真实模型之间切换。
 */
@Configuration
public class AppConfig {

    /**
     * Java 21 虚拟线程：每个任务一个虚拟线程。
     *
     * <p>为什么这里适合用虚拟线程：Agent 的耗时几乎全是"等"——
     * 等模型返回、等数据库、等 HTTP。这类阻塞型 IO 用虚拟线程，
     * 几百个并发任务也只占几十个平台线程，不需要精调线程池大小。
     *
     * <p>注意：它解决的是"线程不够用"，不解决"下游扛不住"。
     * 真正的并发上限要靠信号量或限流。
     */
    @Bean(destroyMethod = "shutdown")
    public ExecutorService agentExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }

    /**
     * 真实模型客户端。只有配置了 agent.llm.provider=openai 才会创建这个 bean。
     */
    @Bean
    @ConditionalOnProperty(name = "agent.llm.provider", havingValue = "openai")
    public LlmClient openAiCompatibleClient(AgentProperties props, ObjectMapper objectMapper) {
        return new OpenAiCompatibleClient(props.getLlm(), objectMapper);
    }

    /**
     * 假模型客户端。默认生效，保证"零配置也能把整个链路跑通"。
     *
     * <p>阅读建议：先把 Mock 跑通，理解主循环怎么转；
     * 再换成真模型，你会发现除了"谁来产生 tool_calls"之外，其它代码一行都不用改。
     * 这就是把 LlmClient 抽成接口的意义。
     */
    @Bean
    @ConditionalOnProperty(name = "agent.llm.provider", havingValue = "mock", matchIfMissing = true)
    public LlmClient mockLlmClient() {
        return new MockLlmClient();
    }
}
