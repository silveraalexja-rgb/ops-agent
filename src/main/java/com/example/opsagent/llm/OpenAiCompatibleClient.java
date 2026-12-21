package com.example.opsagent.llm;

import com.example.opsagent.config.AgentProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * OpenAI 兼容协议的流式客户端。
 *
 * <p>DeepSeek、通义千问、智谱、Kimi、vLLM 本地部署……基本都支持这套协议，
 * 所以这个类换个 base-url 和 model 就能用，不需要为每家写一个客户端。
 *
 * <p>它只做三件事：
 * <ol>
 *   <li>把 LlmRequest 组装成请求 JSON；</li>
 *   <li>读 SSE 流，逐行解析 data: 片段，交给 StreamAccumulator 拼接；</li>
 *   <li>把文本增量通过 listener 抛出去。</li>
 * </ol>
 */
@Slf4j
public class OpenAiCompatibleClient implements LlmClient {

    private final AgentProperties.Llm cfg;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;

    public OpenAiCompatibleClient(AgentProperties.Llm cfg, ObjectMapper objectMapper) {
        this.cfg = cfg;
        this.objectMapper = objectMapper;

        // 流式请求必须把读超时设大，否则模型思考久一点就被掐断
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(10));
        factory.setReadTimeout(Duration.ofSeconds(cfg.getTimeoutSeconds()));

        this.restClient = RestClient.builder()
                .baseUrl(cfg.getBaseUrl())
                .requestFactory(factory)
                .build();
    }

    @Override
    public String name() {
        return "openai-compatible:" + cfg.getModel();
    }

    @Override
    public LlmResponse chat(LlmRequest request, LlmStreamListener listener) {
        if (cfg.getApiKey() == null || cfg.getApiKey().isBlank()) {
            throw new LlmException("没有配置 API Key。请设置环境变量 DEEPSEEK_API_KEY，"
                    + "或把 agent.llm.provider 改回 mock。");
        }

        Map<String, Object> body = buildBody(request);
        int maxAttempts = 2;

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            // 记录"已经往外吐了多少片文字"。
            // 这是重试的关键前提：如果流式输出已经开始，
            // 重试会让前端收到重复的内容（前一次吐了一半），
            // 所以只要已经吐过，就绝不重试。
            AtomicInteger emitted = new AtomicInteger();
            LlmStreamListener safeListener = new LlmStreamListener() {
                @Override
                public void onTextDelta(String delta) {
                    emitted.incrementAndGet();
                    listener.onTextDelta(delta);
                }

                @Override
                public void onReasoningDelta(String delta) {
                    listener.onReasoningDelta(delta);
                }
            };

            try {
                return doStream(body, safeListener);
            } catch (LlmException e) {
                boolean canRetry = e.isRetryable() && emitted.get() == 0 && attempt < maxAttempts;
                if (!canRetry) {
                    throw e;
                }
                log.warn("[llm] 第 {} 次调用失败，{}ms 后重试：{}", attempt, 300L * attempt, e.getMessage());
                sleepQuietly(300L * attempt);
            }
        }
        throw new LlmException("模型调用失败：重试次数已用尽");
    }

    /** 真正发一次请求并消费流。失败一律抛 LlmException，并标明是否可重试。 */
    private LlmResponse doStream(Map<String, Object> body, LlmStreamListener listener) {
        StreamAccumulator accumulator = new StreamAccumulator();
        try {
            // 用 exchange 而不是 retrieve，是因为后者会把响应体整个读完再返回，
            // 那就没有"流"了。exchange 能拿到未消费的 InputStream。
            Void ignored = restClient.post()
                    .uri("/chat/completions")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + cfg.getApiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .exchange((req, res) -> {
                        if (!res.getStatusCode().is2xxSuccessful()) {
                            int code = res.getStatusCode().value();
                            String error = readAll(res.getBody());
                            // 5xx 和 429 值得重试，4xx 说明请求本身有问题，重试没意义
                            throw new LlmException("模型服务返回 " + code + "：" + shorten(error, 500),
                                    null, code >= 500 || code == 429);
                        }
                        consumeSseStream(res.getBody(), accumulator, listener);
                        return null;
                    });
            if (ignored != null) {
                log.debug("unexpected exchange result: {}", ignored);
            }
        } catch (LlmException e) {
            throw e;
        } catch (RuntimeException e) {
            // 业务层主动抛出的异常（比如用户取消任务）要原样往上冒，
            // 不能被包装成"调用模型失败"，否则上层就分不清该重试还是该停下。
            throw e;
        } catch (Exception e) {
            // 连接失败、读超时、连接被重置 —— 都算网络问题，值得重试
            throw new LlmException("调用模型失败：" + e.getMessage(), e, true);
        }

        LlmResponse response = accumulator.toResponse();
        log.debug("[llm] finish={} tools={} usage={}", response.getFinishReason(),
                response.toolCallsOrEmpty().size(), response.getUsage());
        return response;
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ------------------------------------------------------------------
    // 请求组装
    // ------------------------------------------------------------------

    private Map<String, Object> buildBody(LlmRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", cfg.getModel());
        body.put("messages", request.getMessages().stream().map(this::toWireMessage).toList());
        body.put("temperature", request.getTemperature() != null ? request.getTemperature() : cfg.getTemperature());
        body.put("stream", true);
        // 打开它，最后一片才会带 usage，否则拿不到 token 统计
        body.put("stream_options", Map.of("include_usage", true));

        List<Map<String, Object>> toolSpecs = request.getToolSpecs();
        if (toolSpecs != null && !toolSpecs.isEmpty()) {
            body.put("tools", toolSpecs);
            body.put("tool_choice", "auto");
        }
        return body;
    }

    /** 把内部 ChatMsg 翻译成协议要求的 JSON 结构，注意三种角色的字段差异 */
    private Map<String, Object> toWireMessage(ChatMsg msg) {
        Map<String, Object> wire = new LinkedHashMap<>();
        wire.put("role", msg.getRole());

        if (msg.isTool()) {
            // 工具结果：必须带 tool_call_id，否则模型不知道这是谁的结果
            wire.put("tool_call_id", msg.getToolCallId());
            wire.put("content", msg.getContent() == null ? "" : msg.getContent());
            return wire;
        }

        wire.put("content", msg.getContent() == null ? "" : msg.getContent());

        if (msg.getToolCalls() != null && !msg.getToolCalls().isEmpty()) {
            List<Map<String, Object>> calls = new ArrayList<>();
            for (ToolCall tc : msg.getToolCalls()) {
                Map<String, Object> function = new LinkedHashMap<>();
                function.put("name", tc.getName());
                // arguments 原样回传字符串，不要再序列化一次，否则会变成双重转义
                function.put("arguments", tc.getArguments());

                Map<String, Object> call = new LinkedHashMap<>();
                call.put("id", tc.getId());
                call.put("type", "function");
                call.put("function", function);
                calls.add(call);
            }
            wire.put("tool_calls", calls);
        }
        return wire;
    }

    // ------------------------------------------------------------------
    // 流解析
    // ------------------------------------------------------------------

    private void consumeSseStream(InputStream in, StreamAccumulator accumulator, LlmStreamListener listener)
            throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith("data:")) {
                    continue;   // 空行、注释行、event: 行都跳过
                }
                String payload = line.substring("data:".length()).trim();
                if (payload.isEmpty()) {
                    continue;
                }
                if ("[DONE]".equals(payload)) {
                    break;
                }

                JsonNode node = objectMapper.readTree(payload);

                // 有的厂商会在流中途推 error 对象
                if (node.hasNonNull("error")) {
                    throw new LlmException("模型流式返回错误：" + node.get("error"));
                }

                // usage 可能出现在任意一片里
                if (node.has("usage") && !node.get("usage").isNull()) {
                    accumulator.feedUsage(node.get("usage"));
                }

                JsonNode choices = node.path("choices");
                if (!choices.isArray() || choices.isEmpty()) {
                    continue;   // 只带 usage 的那一片，choices 是空数组
                }

                JsonNode choice = choices.get(0);
                if (choice.hasNonNull("finish_reason")) {
                    accumulator.setFinishReason(choice.get("finish_reason").asText());
                }
                accumulator.feedDelta(choice.path("delta"), listener);
            }
        }
    }

    private static String readAll(InputStream in) {
        try (InputStream input = in) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    private static String shorten(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max) + "...";
    }
}
