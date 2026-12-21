package com.example.opsagent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 一条消息。role 有四种：system / user / assistant / tool。
 *
 * <p>tool_calls_json 存的是 assistant 那一轮决定要调的工具有哪些，
 * tool_call_id 存的是 tool 消息回答的是哪一次调用 ——
 * 这两个字段合起来，才能把"模型要调工具 -> 工具执行 -> 结果回填"这条链还原出来。
 */
@Data
@TableName("chat_message")
public class ChatMessage {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long sessionId;

    private String role;

    private String content;

    /** 仅 assistant：这一轮的工具调用，JSON 数组字符串 */
    private String toolCallsJson;

    /** 仅 tool：对应哪一次工具调用 */
    private String toolCallId;

    private LocalDateTime createdAt;
}
