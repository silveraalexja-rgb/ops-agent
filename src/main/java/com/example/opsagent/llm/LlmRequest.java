package com.example.opsagent.llm;

import lombok.Builder;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 一次模型调用的输入。
 *
 * <p>toolSpecs 故意用 List&lt;Map&gt; 而不是 ToolDefinition：
 * llm 包不应该反过来依赖 tool 包。这里要的就是"OpenAI 协议里的那段 JSON"，
 * 由 tool 包负责把自己的注解翻译成这段 JSON。
 */
@Data
@Builder
public class LlmRequest {

    private List<ChatMsg> messages;

    /** 已经序列化好的工具描述，直接塞进请求体 */
    private List<Map<String, Object>> toolSpecs;

    private Double temperature;
}
