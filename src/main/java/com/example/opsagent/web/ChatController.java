package com.example.opsagent.web;

import com.example.opsagent.agent.AgentService;
import com.example.opsagent.entity.ChatMessage;
import com.example.opsagent.entity.ChatSession;
import com.example.opsagent.llm.LlmClient;
import com.example.opsagent.tool.ToolDefinition;
import com.example.opsagent.tool.ToolRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * HTTP 接口层。刻意写得很薄 —— 这里不应该有任何业务逻辑，
 * 只做"参数进、结果出"。所有编排都在 AgentService 里。
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class ChatController {

    private final AgentService agentService;
    private final ToolRegistry toolRegistry;
    private final LlmClient llmClient;

    /** 新建会话 */
    @PostMapping("/sessions")
    public ChatSession createSession(@RequestBody(required = false) Map<String, String> body) {
        String title = body == null ? null : body.get("title");
        return agentService.createSession(title);
    }

    /** 查会话历史（刷新页面时回填） */
    @GetMapping("/sessions/{sessionId}/messages")
    public List<ChatMessage> messages(@PathVariable Long sessionId) {
        return agentService.history(sessionId);
    }

    /**
     * 提问入口。
     *
     * <p>注意它<b>不返回答案</b>，只返回一个 taskId —— 真正的答案走 SSE 推。
     * 这种"提交 + 订阅"的模式，是流式 AI 应用的标准做法。
     */
    @PostMapping("/chat/ask")
    public AgentService.AskResult ask(@RequestBody AskRequest request) {
        return agentService.ask(request.sessionId(), request.message());
    }

    /**
     * SSE 订阅。
     *
     * <p>为什么用 GET：浏览器原生 EventSource 只支持 GET，且不能带自定义 header。
     * 这也是为什么"提问"要单独一个 POST 接口，而不是在 SSE 连接里传消息。
     */
    @GetMapping(value = "/chat/stream/{taskId}", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@PathVariable String taskId) {
        return agentService.subscribe(taskId);
    }

    /** 取消正在执行的任务 */
    @PostMapping("/chat/cancel/{taskId}")
    public Map<String, Object> cancel(@PathVariable String taskId) {
        return Map.of("cancelled", agentService.cancel(taskId));
    }

    /**
     * 工具清单。开发时非常有用：
     * 你能直接看到每个工具自动生成的 JSON Schema，确认模型"看到的说明书"长什么样。
     */
    @GetMapping("/tools")
    public List<Map<String, Object>> tools() {
        return toolRegistry.all().stream().map(this::describe).toList();
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        return Map.of(
                "status", "UP",
                "llm", llmClient.name(),
                "toolCount", toolRegistry.all().size());
    }

    private Map<String, Object> describe(ToolDefinition definition) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("name", definition.name());
        item.put("description", definition.description());
        item.put("risk", definition.risk());
        item.put("function", definition.toOpenAiSpec().get("function"));
        return item;
    }
}
