package com.example.opsagent.llm;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 一次工具调用（模型"想"要执行的动作用这个描述）。
 *
 * <p>id 非常重要：工具结果要靠 id 回填给模型，
 * 并行执行多个工具时也只有 id 能保证结果和调用对得上。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ToolCall {

    /** 模型生成的调用 ID，形如 call_0a1b2c3d */
    private String id;

    /** 工具名，必须和注册时的名字完全一致 */
    private String name;

    /** 参数，原始 JSON 字符串。模型偶尔会给出非法 JSON，调用方必须能兜住 */
    private String arguments;
}
