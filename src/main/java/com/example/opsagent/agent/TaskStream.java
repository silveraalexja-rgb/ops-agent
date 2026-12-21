package com.example.opsagent.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 一次任务的事件通道：把 Agent 产生的事件，通过 SSE 推给前端。
 *
 * <p>这里有两个真实场景才会暴露的问题，代码都处理了：
 *
 * <p><b>1. 订阅晚于生产。</b>
 * 前端是先调 /chat/ask 拿到 taskId，再开 SSE 连接。
 * 中间这几毫秒里 Agent 可能已经开始推事件了，如果直接丢，
 * 用户会看到"少了一步"。所以用一个 backlog 缓存已经发过的事件，
 * 新连接进来先补发一遍。
 *
 * <p><b>2. 客户端随时可能断开。</b>
 * 关页面、切网络、点取消，服务端都会在 send 时拿到异常。
 * 这里不抛出去，而是把这个 emitter 摘掉，不影响其它订阅者。
 */
@Slf4j
public class TaskStream {

    /** backlog 上限。事件里最占地方的是 delta，长时间输出必须设上限，否则内存会涨 */
    private static final int MAX_BACKLOG = 800;

    private final ObjectMapper objectMapper;
    private final List<SseEmitter> emitters = new CopyOnWriteArrayList<>();
    private final List<String> backlog = new ArrayList<>();
    private final Object lock = new Object();
    private boolean closed;

    public TaskStream(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** 前端调用：建立 SSE 连接，并补发之前已经产生的事件 */
    public SseEmitter subscribe() {
        SseEmitter emitter = new SseEmitter(0L);   // 0 = 不超时，由我们自己 complete
        emitter.onCompletion(() -> emitters.remove(emitter));
        emitter.onTimeout(() -> {
            emitters.remove(emitter);
            emitter.complete();
        });
        emitter.onError(e -> emitters.remove(emitter));

        synchronized (lock) {
            for (String json : backlog) {
                if (!write(emitter, json)) {
                    return emitter;
                }
            }
            if (closed) {
                // 任务已经结束了，补发完历史事件就可以关掉了
                emitter.complete();
                return emitter;
            }
            emitters.add(emitter);
        }
        return emitter;
    }

    public void send(AgentEvent event) {
        String json;
        try {
            json = objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            log.warn("事件序列化失败: {}", event.type(), e);
            return;
        }

        synchronized (lock) {
            if (closed) {
                return;
            }
            if (backlog.size() < MAX_BACKLOG) {
                backlog.add(json);
            }
            List<SseEmitter> dead = new ArrayList<>();
            for (SseEmitter emitter : emitters) {
                if (!write(emitter, json)) {
                    dead.add(emitter);
                }
            }
            emitters.removeAll(dead);
        }
    }

    /** 任务结束：关掉所有连接 */
    public void complete() {
        synchronized (lock) {
            if (closed) {
                return;
            }
            closed = true;
            for (SseEmitter emitter : emitters) {
                try {
                    emitter.complete();
                } catch (Exception e) {
                    log.debug("complete 失败，忽略", e);
                }
            }
            emitters.clear();
        }
    }

    public boolean isClosed() {
        synchronized (lock) {
            return closed;
        }
    }

    private boolean write(SseEmitter emitter, String json) {
        try {
            // 用 JSON 作为 data 的媒体类型，前端拿到的 e.data 就是原始 JSON 字符串
            emitter.send(SseEmitter.event().data(json, MediaType.APPLICATION_JSON));
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
