package com.example.opsagent.ratelimit;

import com.example.opsagent.config.AgentProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 固定窗口限流：每个调用方每小时最多 N 次。
 *
 * <p>这里刻意写了两种实现，是为了演示一个很实用的工程习惯：
 * <b>外部依赖要有降级路径。</b>
 *
 * <p>优先用 Redis 的 INCR（多实例部署时计数才是全局准确的）；
 * Redis 连不上就退化成单机内存计数 —— 精度差一点，但服务不挂。
 * 对 Agent 这种"一次调用就花钱"的接口，限流挂掉比限流不准危险得多。
 *
 * <p>后续可以改成滑动窗口或令牌桶。
 */
@Slf4j
@Component
public class RateLimiter {

    private final AgentProperties properties;
    private final StringRedisTemplate redisTemplate;

    /** 降级用的本地计数：key -> (窗口号, 次数) */
    private final Map<String, WindowCounter> localCounters = new ConcurrentHashMap<>();

    public RateLimiter(AgentProperties properties, StringRedisTemplate redisTemplate) {
        this.properties = properties;
        this.redisTemplate = redisTemplate;
    }

    public void check(String key) {
        if (!properties.getRateLimit().isEnabled()) {
            return;
        }
        int limit = properties.getRateLimit().getPermitsPerHour();
        long window = System.currentTimeMillis() / 3_600_000L;//一个小时内都是同一个key

        long count = incrWithRedis(key, window);
        if (count > limit) {
            throw new RateLimitException("请求过于频繁，每小时上限 " + limit + " 次，请稍后再试");
        }
    }

    private long incrWithRedis(String key, long window) {
        String redisKey = "ops-agent:rate:" + key + ":" + window;
        try {
            Long count = redisTemplate.opsForValue().increment(redisKey);
            if (count != null && count == 1L) {
                redisTemplate.expire(redisKey, Duration.ofHours(1));
            }
            return count == null ? 0 : count;
        } catch (Exception e) {
            // Redis 没装 / 挂了，走本地计数。注意只打 debug，否则每次请求都刷日志
            log.debug("Redis 不可用，限流降级为单机内存计数: {}", e.toString());
            return localCounters.computeIfAbsent(key, k -> new WindowCounter())
                    .increment(window);
        }
    }

    private static final class WindowCounter {
        private final AtomicLong count = new AtomicLong();
        private volatile long window = -1;

        long increment(long currentWindow) {
            if (window != currentWindow) {
                synchronized (this) {
                    if (window != currentWindow) {
                        window = currentWindow;
                        count.set(0);
                    }
                }
            }
            return count.incrementAndGet();
        }
    }
}
