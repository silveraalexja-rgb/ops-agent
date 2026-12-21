package com.example.opsagent.agent;

import com.example.opsagent.llm.LlmUsage;
import lombok.Getter;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 一次"用户提问 -> Agent 完成回答"的执行单元。
 *
 * <p>为什么要有这个类，而不是在 Controller 里直接跑：
 * <ol>
 *   <li>用户点"取消"时，需要一个能被外部打断的句柄 —— 就是 cancelled 这个标志位；</li>
 *   <li>SSE 需要按 taskId 找到对应的通道 —— 就是 stream；</li>
 *   <li>异步执行需要一个身份，方便打日志、写 tool_call_log —— 就是 id。</li>
 * </ol>
 *
 * <p>注意 cancelled 用 AtomicBoolean 而不是普通 boolean：
 * 它会被 HTTP 线程写、被工作线程读，必须保证可见性。
 */
@Getter
public class AgentTask {

    private final String id;
    private final Long sessionId;
    private final String input;
    private final TaskStream stream;

    /** 用户是否按下了取消 */
    private final AtomicBoolean cancelled = new AtomicBoolean(false);

    /**
     * 本次任务累计消耗的 token。
     *
     * <p>为什么要在任务级别累计而不是只记在日志里：
     * 一次提问可能要走 3 轮模型调用，用户关心的是"我这一问花了多少"，
     * 前端在 done 事件里显示这个数字，成本就变得可见了。
     */
    private final LlmUsage usage = new LlmUsage();

    private final long createdAt = System.currentTimeMillis();

    private volatile boolean finished;

    public AgentTask(String id, Long sessionId, String input, TaskStream stream) {
        this.id = id;
        this.sessionId = sessionId;
        this.input = input;
        this.stream = stream;
    }

    /**
     * 请求取消。注意这里只是"立个牌子"，
     * 真正停下来要等 AgentLoop 在下一个检查点看到它 —— 这是协作式中断。
     */
    public void cancel() {
        cancelled.set(true);
    }

    public boolean isCancelled() {
        return cancelled.get();
    }

    public void markFinished() {
        this.finished = true;
    }

    /** 累加一轮模型调用的用量 */
    public void addUsage(LlmUsage delta) {
        if (delta == null) {
            return;
        }
        usage.setPromptTokens(usage.getPromptTokens() + delta.getPromptTokens());
        usage.setCompletionTokens(usage.getCompletionTokens() + delta.getCompletionTokens());
        usage.setTotalTokens(usage.getTotalTokens() + delta.getTotalTokens());
    }
}
