package com.example.opsagent.llm;

/**
 * 调模型过程中的异常统一包这个。
 *
 * <p>单独一个类型是为了让上层能精确地只捕获"模型出了问题"，
 * 而不是把空指针之类的 bug 也一起吞掉。
 *
 * <p>{@code retryable} 是给重试逻辑看的：
 * 网络抖动、5xx、429 值得重试一次；401（Key 错了）、403、404 重试一百次也没用，
 * 只会浪费时间还多算一次调用。
 */
public class LlmException extends RuntimeException {

    /** 是否属于"重试可能有用"的错误 */
    private final boolean retryable;

    public LlmException(String message) {
        this(message, null, false);
    }

    public LlmException(String message, Throwable cause) {
        this(message, cause, false);
    }

    public LlmException(String message, Throwable cause, boolean retryable) {
        super(message, cause);
        this.retryable = retryable;
    }

    public boolean isRetryable() {
        return retryable;
    }
}
