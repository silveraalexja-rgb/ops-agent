package com.example.opsagent.agent;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.opsagent.config.AgentProperties;
import com.example.opsagent.entity.ChatMessage;
import com.example.opsagent.entity.ChatSession;
import com.example.opsagent.llm.ChatMsg;
import com.example.opsagent.mapper.ChatMessageMapper;
import com.example.opsagent.mapper.ChatSessionMapper;
import com.example.opsagent.ratelimit.RateLimiter;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;

/**
 * 业务编排层：Controller 和 AgentLoop 之间的那一层。
 *
 * <p>它负责 Loop 不该管的事：
 * <ul>
 *   <li>会话读写（MyBatis-Plus）</li>
 *   <li>组装上下文：系统提示词 + 历史消息 + 本次提问</li>
 *   <li>把任务丢到虚拟线程池里异步跑，立刻把 taskId 还给前端</li>
 *   <li>兜住 AgentLoop 抛出的异常，转成 error 事件</li>
 * </ul>
 *
 * <p>为什么是异步：一次 Agent 推理可能十几秒，同步接口会一直占着请求。
 * 异步 + SSE 的组合，让"接口立刻返回"和"结果持续推送"同时成立。
 */
@Slf4j
@Service
public class AgentService {

    /**
     * 系统提示词。它是 Agent 的"岗位说明书"，比任何代码都更能决定输出质量。
     * 这里刻意写得很短，你可以对比着改：删掉第 1 条看模型会不会开始编数据。
     */
    private static final String SYSTEM_PROMPT = """
            你是一名企业 IT 运维助手，负责根据工具返回的真实数据排查线上问题。

            工作原则：
            1. 先取数据，再下结论。不要臆造服务器指标、日志或运维手册里的内容。
            2. 需要多个信息时，在同一轮里同时调用多个工具，不要一个接一个慢慢来。
            3. 高风险操作（如重启服务）必须先说明理由；只有用户明确要求时才传 confirm=true。
            4. 最终回答用中文，分点陈述：先给结论，再给依据，最后给可执行的建议。
            """;

    private final ChatSessionMapper sessionMapper;
    private final ChatMessageMapper messageMapper;
    private final AgentLoop agentLoop;
    private final AgentProperties properties;
    private final ObjectMapper objectMapper;
    private final RateLimiter rateLimiter;
    private final ExecutorService pool;

    /** taskId -> 任务。真实项目里应该放 Redis，这里放内存够用，也方便你调试 */
    private final Map<String, AgentTask> tasks = new ConcurrentHashMap<>();

    public AgentService(ChatSessionMapper sessionMapper,
                        ChatMessageMapper messageMapper,
                        AgentLoop agentLoop,
                        AgentProperties properties,
                        ObjectMapper objectMapper,
                        RateLimiter rateLimiter,
                        @Qualifier("agentExecutor") ExecutorService pool) {
        this.sessionMapper = sessionMapper;
        this.messageMapper = messageMapper;
        this.agentLoop = agentLoop;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.rateLimiter = rateLimiter;
        this.pool = pool;
    }

    // ------------------------------------------------------------------
    // 对外能力
    // ------------------------------------------------------------------

    public ChatSession createSession(String title) {
        ChatSession session = new ChatSession();
        session.setTitle(title == null || title.isBlank() ? "新会话" : title.trim());
        session.setCreatedAt(LocalDateTime.now());
        session.setUpdatedAt(LocalDateTime.now());
        sessionMapper.insert(session);
        return session;
    }

    /**
     * 提交一次提问。注意它是"立刻返回"的 —— 真正的推理在虚拟线程里跑。
     */
    public AskResult ask(Long sessionId, String userInput) {
        if (userInput == null || userInput.isBlank()) {
            throw new IllegalArgumentException("提问内容不能为空");
        }
        rateLimiter.check("chat");

        ChatSession session = resolveSession(sessionId, userInput);

        // 顺序很重要：先读历史，再存本次提问。
        // 反过来的话，本次提问会在历史里出现两次。
        List<ChatMsg> messages = new ArrayList<>();
        messages.add(ChatMsg.system(SYSTEM_PROMPT));
        messages.addAll(loadHistory(session.getId()));
        messages.add(ChatMsg.user(userInput));

        saveMessage(session.getId(), "user", userInput);
        touch(session);

        String taskId = UUID.randomUUID().toString().replace("-", "");
        AgentTask task = new AgentTask(taskId, session.getId(), userInput, new TaskStream(objectMapper));
        tasks.put(taskId, task);

        // 提交到虚拟线程池，方法立即返回
        pool.submit(() -> runTask(task, messages));

        log.info("任务 {} 已创建，会话 {}，输入: {}", taskId, session.getId(), abbreviate(userInput));
        return new AskResult(taskId, session.getId());
    }

    public SseEmitter subscribe(String taskId) {
        AgentTask task = tasks.get(taskId);
        if (task == null) {
            throw new IllegalArgumentException("任务不存在或已过期: " + taskId);
        }
        return task.getStream().subscribe();
    }

    public boolean cancel(String taskId) {
        AgentTask task = tasks.get(taskId);
        if (task == null) {
            return false;
        }
        task.cancel();
        log.info("任务 {} 收到取消请求", taskId);
        return true;
    }

    public List<ChatMessage> history(Long sessionId) {
        return messageMapper.selectList(new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getSessionId, sessionId)
                .orderByAsc(ChatMessage::getId));
    }

    // ------------------------------------------------------------------
    // 内部实现
    // ------------------------------------------------------------------

    private void runTask(AgentTask task, List<ChatMsg> messages) {
        TaskStream stream = task.getStream();
        try {
            String answer = agentLoop.run(task, messages);

            if (answer == null) {
                // null 代表被取消，loop 里已经不再产出内容
                stream.send(AgentEvent.done(null, true, task.getUsage()));
            } else {
                saveMessage(task.getSessionId(), "assistant", answer);
                stream.send(AgentEvent.done(answer, false, task.getUsage()));
            }
        } catch (Exception e) {
            log.error("任务 {} 执行失败", task.getId(), e);
            String reason = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            stream.send(AgentEvent.error("执行失败：" + reason));
        } finally {
            stream.complete();
            task.markFinished();
        }
    }

    private ChatSession resolveSession(Long sessionId, String firstMessage) {
        if (sessionId != null) {
            ChatSession existing = sessionMapper.selectById(sessionId);
            if (existing != null) {
                return existing;
            }
        }
        return createSession(titleOf(firstMessage));
    }

    /**
     * 组装历史上下文：取最近 N 条，再从新到旧按字符预算裁剪。
     *
     * <p>为什么还要按字符裁：消息条数一样的情况下，内容长度可能差 10 倍。
     * 只按条数限制，迟早会被一个贴了长日志的用户把上下文撑爆。
     *
     * <p>这里只回放 user / assistant 的自然语言。
     * 不回放 tool 消息是因为：协议要求 tool 消息必须紧跟在带 tool_calls 的
     * assistant 消息后面，裁剪时很容易破坏这个配对关系，导致请求被拒。
     * 代价是模型看不到历史工具输出；更严谨的做法是保留 tool 消息并在裁剪时维护配对关系。
     */
    private List<ChatMsg> loadHistory(Long sessionId) {
        List<ChatMessage> recent = messageMapper.selectList(new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getSessionId, sessionId)
                .orderByDesc(ChatMessage::getId)
                .last("LIMIT " + properties.getLoop().getHistoryMessages()));

        Deque<ChatMsg> ordered = new ArrayDeque<>();
        int budget = properties.getLoop().getHistoryChars();

        for (int i = recent.size() - 1; i >= 0; i--) {
            ChatMessage message = recent.get(i);
            if (!"user".equals(message.getRole()) && !"assistant".equals(message.getRole())) {
                continue;
            }
            String content = message.getContent();
            if (content == null || content.isBlank()) {
                continue;
            }
            if (content.length() > budget) {
                break;   // 再往前更老，直接停
            }
            budget -= content.length();
            ordered.addFirst(ChatMsg.builder().role(message.getRole()).content(content).build());
        }
        return new ArrayList<>(ordered);
    }

    private void saveMessage(Long sessionId, String role, String content) {
        ChatMessage message = new ChatMessage();
        message.setSessionId(sessionId);
        message.setRole(role);
        message.setContent(content);
        message.setCreatedAt(LocalDateTime.now());
        messageMapper.insert(message);
    }

    private void touch(ChatSession session) {
        session.setUpdatedAt(LocalDateTime.now());
        sessionMapper.updateById(session);
    }

    private static String titleOf(String input) {
        String flat = input.replaceAll("\\s+", " ").trim();
        return flat.length() <= 24 ? flat : flat.substring(0, 24) + "…";
    }

    private static String abbreviate(String text) {
        String flat = text.replaceAll("\\s+", " ");
        return flat.length() <= 60 ? flat : flat.substring(0, 60) + "…";
    }

    /**
     * 定时清理已完成的任务，防止 tasks 这个 Map 无限增长。
     *
     * <p>这是个很容易被忽视的"内存泄漏"点：每个任务都持有一个 TaskStream
     * 和最多 800 条事件备份，跑一天不清理就能吃掉不少内存。
     */
    @Scheduled(fixedDelay = 60_000)
    public void evictFinishedTasks() {
        long deadline = System.currentTimeMillis() - 10 * 60_000L;
        int before = tasks.size();
        tasks.entrySet().removeIf(entry ->
                entry.getValue().isFinished() && entry.getValue().getCreatedAt() < deadline);
        if (tasks.size() != before) {
            log.debug("清理已完成任务: {} -> {}", before, tasks.size());
        }
    }

    /** 一次提问的结果：前端拿着 taskId 去订阅 SSE */
    public record AskResult(String taskId, Long sessionId) {
    }
}
