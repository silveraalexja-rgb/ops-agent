package com.example.opsagent.ratelimit;

/**
 * 触发限流时抛这个。GlobalExceptionHandler 会把它翻译成 429。
 */
public class RateLimitException extends RuntimeException {

    public RateLimitException(String message) {
        super(message);
    }
}
