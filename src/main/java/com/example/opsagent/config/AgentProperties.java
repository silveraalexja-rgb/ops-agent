package com.example.opsagent.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 所有可调参数集中在这里，对应 application.yml 里的 agent.* 前缀。
 *
 * <p>为什么单独抽一个类，而不是到处 @Value：
 * 一是参数一多 @Value 就散得到处都是，二是 IDEA 能对这个类做配置补全和跳转。
 */
@Data
@ConfigurationProperties(prefix = "agent")
public class AgentProperties {

    private Llm llm = new Llm();
    private Loop loop = new Loop();
    private RateLimit rateLimit = new RateLimit();

    /** 模型相关配置 */
    @Data
    public static class Llm {
        /** mock = 不调真实模型；openai = 走 OpenAI 兼容协议的任意厂商 */
        private String provider = "mock";
        private String baseUrl = "https://api.deepseek.com";
        private String apiKey = "";
        private String model = "deepseek-chat";
        private Double temperature = 0.2;
        private int timeoutSeconds = 120;
    }

    /** Agent 主循环相关配置 */
    @Data
    public static class Loop {
        /** 最多几轮"模型 -> 工具 -> 模型"，超过就强行收尾，防止死循环烧钱 */
        private int maxSteps = 6;
        /** 单个工具的执行超时（秒）。工具可能卡住，必须兜底 */
        private int toolTimeoutSeconds = 10;
        /** 最多带多少条历史消息给模型 */
        private int historyMessages = 20;
        /** 历史消息总字符预算，超了就从最老的开始丢 */
        private int historyChars = 8000;
        /** 一轮里出现多个工具调用时，是否并行执行 */
        private boolean parallelTools = true;
        /** 单个任务最多消耗多少 token，超了就中止后续轮次。0 表示不限制 */
        private int maxTokensPerTask = 8000;
    }

    /** 限流配置 */
    @Data
    public static class RateLimit {
        private boolean enabled = false;
        private int permitsPerHour = 100;
    }
}
