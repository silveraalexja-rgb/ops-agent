package com.example.opsagent.agent;

/**
 * 用户主动取消任务时抛这个。
 *
 * <p>为什么用异常而不是返回一个"已取消"的布尔值：
 * 取消可能发生在很深的调用栈里（比如模型流式输出的回调中），
 * 一层层 return 上去要改一堆方法签名，异常才是这里最干净的出路。
 *
 * <p>它是 RuntimeException，所以会穿过 LlmClient 的异常包装，
 * 一路冒到 AgentLoop 手里。
 */
public class TaskCancelledException extends RuntimeException {

    public TaskCancelledException() {
        super("任务已被用户取消");
    }
}
