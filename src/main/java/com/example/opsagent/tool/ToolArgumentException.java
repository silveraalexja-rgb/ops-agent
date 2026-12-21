package com.example.opsagent.tool;

/**
 * 模型给的参数不合法时抛这个。
 *
 * <p>它和 ToolResult.fail 的区别：
 * 这是一个"执行前"的失败，被 ToolExecutor 捕获后同样会转成 ToolResult.fail，
 * 最终还是会回填给模型。拆成异常只是为了让代码分支清晰。
 */
public class ToolArgumentException extends RuntimeException {

    public ToolArgumentException(String message) {
        super(message);
    }
}
