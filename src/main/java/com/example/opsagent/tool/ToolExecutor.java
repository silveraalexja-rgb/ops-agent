package com.example.opsagent.tool;

import com.example.opsagent.config.AgentProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 工具执行器：把"模型给的一段 JSON 参数"变成"一次真实的方法调用"。
 *
 * <p>它要处理四件脏活，保证"模型给的一段 JSON 参数"最终变成一次可控的方法调用：
 * <ol>
 *   <li><b>参数校验</b>：必填项没给、类型对不上，要给出人能看懂的报错；</li>
 *   <li><b>超时</b>：工具可能卡死（查库很慢、下游挂了），必须能被掐断；</li>
 *   <li><b>异常兜底</b>：工具抛异常不能把整轮对话炸掉，要转成"失败结果"喂回模型；</li>
 *   <li><b>输出截断</b>：工具返回 10MB 日志会直接把上下文撑爆、把 token 烧光。</li>
 * </ol>
 */
@Slf4j
@Component
public class ToolExecutor {

    /** 单次工具输出最多回填多少字符。超了就截断，宁可丢信息也不能撑爆上下文 */
    private static final int MAX_OUTPUT_CHARS = 4000;

    private final ToolRegistry registry;
    private final ObjectMapper objectMapper;
    private final ExecutorService executor;
    private final AgentProperties properties;

    public ToolExecutor(ToolRegistry registry,
                        ObjectMapper objectMapper,
                        @Qualifier("agentExecutor") ExecutorService executor,
                        AgentProperties properties) {
        this.registry = registry;
        this.objectMapper = objectMapper;
        this.executor = executor;
        this.properties = properties;
    }

    public ToolResult execute(String toolName, String argumentsJson) {
        ToolDefinition definition = registry.find(toolName).orElse(null);
        if (definition == null) {
            // 模型幻觉出一个不存在的工具是很常见的，把可用清单告诉它，它下一轮通常会改
            return ToolResult.fail(toolName,
                    "工具不存在: " + toolName + "，可用工具: " + registry.names(), 0);
        }

        long start = System.currentTimeMillis();
        Object[] args;
        try {
            args = buildArgs(definition, argumentsJson);
        } catch (ToolArgumentException e) {
            return ToolResult.fail(toolName, e.getMessage(), System.currentTimeMillis() - start);
        }

        // 丢到虚拟线程里执行，才能对它做超时控制
        Future<ToolResult> future = executor.submit(() -> invoke(definition, args));
        long timeoutSeconds = properties.getLoop().getToolTimeoutSeconds();
        try {
            return future.get(timeoutSeconds, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            log.warn("工具 {} 执行超时 {}s", toolName, timeoutSeconds);
            return ToolResult.fail(toolName, "执行超时（超过 " + timeoutSeconds + " 秒）",
                    System.currentTimeMillis() - start);
        } catch (ExecutionException e) {
            return ToolResult.fail(toolName, "执行异常: " + rootMessage(e),
                    System.currentTimeMillis() - start);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ToolResult.fail(toolName, "执行被中断", System.currentTimeMillis() - start);
        }
    }

    private ToolResult invoke(ToolDefinition definition, Object[] args) {
        long start = System.currentTimeMillis();
        try {
            Object result = definition.call(args);
            String output = result == null ? "（工具无返回值）" : String.valueOf(result);
            return ToolResult.ok(definition.name(), truncate(output), System.currentTimeMillis() - start);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getTargetException();
            log.warn("工具 {} 抛异常", definition.name(), cause);
            return ToolResult.fail(definition.name(), messageOf(cause), System.currentTimeMillis() - start);
        } catch (Exception e) {
            log.warn("工具 {} 调用失败", definition.name(), e);
            return ToolResult.fail(definition.name(), messageOf(e), System.currentTimeMillis() - start);
        }
    }

    /**
     * 按 @ToolParam 声明的顺序，把 JSON 参数转成反射调用需要的 Object[]。
     * 顺序必须和形参顺序一致，否则参数会错位 —— 这是反射调用最容易踩的坑。
     */
    private Object[] buildArgs(ToolDefinition definition, String argumentsJson) {
        JsonNode root;
        if (argumentsJson == null || argumentsJson.isBlank()) {
            root = JsonNodeFactory.instance.objectNode();
        } else {
            try {
                root = objectMapper.readTree(argumentsJson);
            } catch (JsonProcessingException e) {
                throw new ToolArgumentException("参数不是合法 JSON：" + argumentsJson);
            }
        }

        List<ParamMeta> params = definition.params();
        Object[] args = new Object[params.size()];
        List<String> missing = new ArrayList<>();

        for (int i = 0; i < params.size(); i++) {
            ParamMeta param = params.get(i);
            JsonNode node = root.get(param.name());

            if (node == null || node.isNull()) {
                if (param.required()) {
                    missing.add(param.name());
                }
                args[i] = defaultValue(param.type());
                continue;
            }
            try {
                args[i] = objectMapper.convertValue(node, param.type());
            } catch (IllegalArgumentException e) {
                throw new ToolArgumentException("参数 " + param.name() + " 类型不对，期望 "
                        + param.type().getSimpleName() + "，实际收到 " + node);
            }
        }

        if (!missing.isEmpty()) {
            throw new ToolArgumentException("缺少必填参数: " + String.join(", ", missing));
        }
        return args;
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) {
            return null;
        }
        if (type == boolean.class) {
            return false;
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == double.class) {
            return 0.0d;
        }
        if (type == float.class) {
            return 0.0f;
        }
        return 0;
    }

    private static String truncate(String text) {
        if (text.length() <= MAX_OUTPUT_CHARS) {
            return text;
        }
        return text.substring(0, MAX_OUTPUT_CHARS) + "\n...（输出过长已截断，原长度 " + text.length() + " 字符）";
    }

    private static String messageOf(Throwable t) {
        String message = t.getMessage();
        return message == null || message.isBlank() ? t.getClass().getSimpleName() : message;
    }

    private static String rootMessage(Throwable t) {
        Throwable cause = t.getCause() == null ? t : t.getCause();
        return messageOf(cause);
    }
}
