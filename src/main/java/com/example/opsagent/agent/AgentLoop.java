package com.example.opsagent.agent;

import com.example.opsagent.config.AgentProperties;
import com.example.opsagent.entity.ToolCallLog;
import com.example.opsagent.llm.ChatMsg;
import com.example.opsagent.llm.LlmClient;
import com.example.opsagent.llm.LlmRequest;
import com.example.opsagent.llm.LlmResponse;
import com.example.opsagent.llm.ToolCall;
import com.example.opsagent.mapper.ToolCallLogMapper;
import com.example.opsagent.tool.ToolExecutor;
import com.example.opsagent.tool.ToolRegistry;
import com.example.opsagent.tool.ToolResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

/**
 * Agent 的心脏：ReAct 主循环。
 *
 * <p>整个"智能体"的魔法，其实就是下面这个 while 循环，一句话概括：
 *
 * <pre>
 *   把消息和工具清单发给模型
 *     -> 模型要么给出答案（结束）
 *     -> 要么说"我要调这几个工具"
 *     -> 我们把工具真实执行一遍，把结果追加进消息
 *     -> 再发回给模型，让它基于真实数据继续
 * </pre>
 *
 * <p>所谓 ReAct（Reason + Act），就是"想一想、做一做、看结果、再想想"。
 * 模型本身没有记忆，它的"记忆"就是每次请求时传给它的那个 messages 列表 ——
 * 这也是为什么上下文管理（裁剪、摘要）是 Agent 工程师的核心工作之一。
 *
 * <p><b>这个类只负责"决策 + 执行"，不负责持久化和 SSE 收尾</b>，
 * 那是 AgentService 的事。保持边界清晰，代码才好读。
 */
@Slf4j
@Component
public class AgentLoop {

    private final LlmClient llmClient;
    private final ToolRegistry toolRegistry;
    private final ToolExecutor toolExecutor;
    private final ToolCallLogMapper toolCallLogMapper;
    private final AgentProperties properties;
    private final ExecutorService pool;

    public AgentLoop(LlmClient llmClient,
                     ToolRegistry toolRegistry,
                     ToolExecutor toolExecutor,
                     ToolCallLogMapper toolCallLogMapper,
                     AgentProperties properties,
                     @Qualifier("agentExecutor") ExecutorService pool) {
        this.llmClient = llmClient;
        this.toolRegistry = toolRegistry;
        this.toolExecutor = toolExecutor;
        this.toolCallLogMapper = toolCallLogMapper;
        this.properties = properties;
        this.pool = pool;
    }

    /**
     * 跑完一轮完整的推理-行动循环。
     *
     * @return 最终回答；如果中途被用户取消，返回 null
     */
    public String run(AgentTask task, List<ChatMsg> messages) {
        TaskStream stream = task.getStream();
        int maxSteps = properties.getLoop().getMaxSteps();
        List<Map<String, Object>> toolSpecs = toolRegistry.openAiSpecs();
        List<ChatMsg> context = new ArrayList<>(messages);

        for (int step = 1; step <= maxSteps; step++) {

            // 检查点 1：每一步开始前看一眼有没有被取消。
            // 这就是"协作式取消"——不在任意指令处强行杀线程，只在约定的安全点停。
            if (task.isCancelled()) {
                log.info("任务 {} 在第 {} 步被取消", task.getId(), step);
                return null;
            }

            stream.send(AgentEvent.step(step, maxSteps,
                    step == 1 ? "正在分析问题，决定要不要查数据" : "正在整理排查结果"));

            LlmResponse response;
            try {
                response = llmClient.chat(
                        LlmRequest.builder()
                                .messages(new ArrayList<>(context))
                                .toolSpecs(toolSpecs)
                                .build(),
                        // 模型每吐一个字，就立刻推给前端
                        delta -> {
                            // 检查点 2：流式输出过程中也要能被打断。
                            // 如果只在每步开头检查，用户在模型"正在打字"时点取消，
                            // 得等这一整段输出完才生效 —— 体验上就是"点了没反应"。
                            if (task.isCancelled()) {
                                throw new TaskCancelledException();
                            }
                            stream.send(AgentEvent.delta(delta));
                        });
            } catch (TaskCancelledException e) {
                log.info("任务 {} 在流式输出阶段被取消", task.getId());
                return null;
            }

            // 检查点 3：流刚结束、还没落库之前，再确认一次
            if (task.isCancelled()) {
                return null;
            }

            task.addUsage(response.getUsage());

            // 没有工具调用 = 模型给出了最终答案，循环结束
            if (!response.hasToolCalls()) {
                String answer = response.getContent();
                return (answer == null || answer.isBlank()) ? "（模型没有返回内容）" : answer;
            }
            // 预算检查：只有"还要继续下一轮"才需要看预算
            // 已经给出答案的，直接返回答案，不管花多少
            int maxTokens = properties.getLoop().getMaxTokensPerTask();
            if (maxTokens > 0 && task.getUsage().getTotalTokens() >= maxTokens) {
                log.warn("任务 {} 超出 token 预算：{} / {}", task.getId(),
                        task.getUsage().getTotalTokens(), maxTokens);
                return "⚠️ 本次排查已消耗 " + task.getUsage().getTotalTokens()
                        + " token，达到预算上限（" + maxTokens + "），已停止继续调用工具。\n"
                        + "建议把问题拆小一点，或调高 agent.loop.max-tokens-per-task。";
            }
            List<ToolCall> calls = response.toolCallsOrEmpty();
            log.info("任务 {} 第 {} 步，模型请求调用 {} 个工具: {}", task.getId(), step, calls.size(),
                    calls.stream().map(ToolCall::getName).toList());

            // 关键一步：把"模型要调工具"这件事也写回上下文。
            // 少了这条 assistant 消息，模型下一轮会不知道自己为什么能看到工具结果。
            context.add(ChatMsg.assistant(response.getContent(), calls));

            for (ToolCall call : calls) {
                stream.send(AgentEvent.toolCall(call.getId(), call.getName(), call.getArguments()));
            }

            List<ToolResult> results = executeTools(calls);

            for (int i = 0; i < calls.size(); i++) {
                ToolCall call = calls.get(i);
                ToolResult result = results.get(i);

                stream.send(AgentEvent.toolResult(call.getId(), call.getName(),
                        result.success(), result.costMs(), result.output()));

                // 结果回填时用 tool_call_id 对齐，顺序错了模型会读到别人的结果
                context.add(ChatMsg.tool(call.getId(), result.toModelContent()));

                saveLog(task, call, result);
            }
        }

        log.warn("任务 {} 达到最大步数 {}，强制收尾", task.getId(), maxSteps);
        return "⚠️ 已达到最大执行步数（" + maxSteps + " 步），为避免死循环已终止。\n"
                + "建议把问题拆小一点，或者直接说明你要查哪台机器、哪个服务。";
    }

    /**
     * 执行这一轮的所有工具调用。
     *
     * <p>并行 or 串行，是这个项目最值得讲的一个优化点：
     * <ul>
     *   <li>串行：3 个工具各 800ms，用户等 2.4s；</li>
     *   <li>并行：3 个工具同时跑，用户等 0.8s。</li>
     * </ul>
     * 前提是这些工具之间<b>确实没有依赖</b>。如果第二个工具的入参要第一个工具的输出，
     * 强行并行就会传错参数 —— 所以这里按"模型一次给出的调用集合"来判断，
     * 同一轮里的调用被认为是互相独立的（这也是业界通行做法）。
     */
    private List<ToolResult> executeTools(List<ToolCall> calls) {
        int size = calls.size();
        List<ToolResult> results = new ArrayList<>(size);

        boolean parallel = properties.getLoop().isParallelTools() && size > 1;
        if (!parallel) {
            for (ToolCall call : calls) {
                results.add(toolExecutor.execute(call.getName(), call.getArguments()));
            }
            return results;
        }

        List<Future<ToolResult>> futures = new ArrayList<>(size);
        for (ToolCall call : calls) {
            // 虚拟线程：提交即返回，不占平台线程等待
            futures.add(pool.submit(() -> toolExecutor.execute(call.getName(), call.getArguments())));
        }
        for (int i = 0; i < size; i++) {
            try {
                results.add(futures.get(i).get());
            } catch (ExecutionException e) {
                results.add(ToolResult.fail(calls.get(i).getName(),
                        "并发执行失败: " + e.getCause(), 0));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                results.add(ToolResult.fail(calls.get(i).getName(), "并发执行被中断", 0));
            }
        }
        return results;
    }

    /**
     * 写一条调用流水。
     * 用 try-catch 包住：可观测性很重要，但"记录失败"绝不能反过来把主流程搞挂。
     */
    private void saveLog(AgentTask task, ToolCall call, ToolResult result) {
        try {
            ToolCallLog row = new ToolCallLog();
            row.setTaskId(task.getId());
            row.setSessionId(task.getSessionId());
            row.setToolName(call.getName());
            row.setArguments(call.getArguments());
            row.setOutput(result.output());
            row.setSuccess(result.success());
            row.setCostMs((int) result.costMs());
            row.setCreatedAt(LocalDateTime.now());
            toolCallLogMapper.insert(row);
        } catch (Exception e) {
            log.warn("写工具调用流水失败，忽略: {}", e.toString());
        }
    }
}
