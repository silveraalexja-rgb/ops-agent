package com.example.opsagent.tool;

/**
 * 一次工具执行的结果。
 *
 * <p>注意失败也会返回一个 ToolResult，而不是抛异常 ——
 * 因为失败信息本身就是要喂给模型的输入："你刚才参数写错了，缺少 host"，
 * 模型看到之后有机会自我修正，这比直接让整轮对话挂掉好得多。
 *
 * @param toolName 工具名
 * @param success  是否成功
 * @param output   输出内容（成功是结果，失败是错误原因）
 * @param costMs   耗时，用来做可观测性统计
 */
public record ToolResult(String toolName, boolean success, String output, long costMs) {

    public static ToolResult ok(String toolName, String output, long costMs) {
        return new ToolResult(toolName, true, output, costMs);
    }

    public static ToolResult fail(String toolName, String error, long costMs) {
        return new ToolResult(toolName, false, error, costMs);
    }

    /** 回填给模型时加上醒目前缀，模型更容易意识到"这次失败了" */
    public String toModelContent() {
        return success ? output : "【工具执行失败】" + output;
    }
}
