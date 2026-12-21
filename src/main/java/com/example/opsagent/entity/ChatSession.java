package com.example.opsagent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 会话：一段连续的对话。
 *
 * <p>为什么要单独一张表而不是只存消息：
 * 前端需要会话列表、需要按会话查历史、也需要一个地方挂"标题"。
 * 这些信息挂在每条消息上会重复存储。
 */
@Data
@TableName("chat_session")
public class ChatSession {

    @TableId(type = IdType.ASSIGN_ID)   // 雪花 ID，插入时由 MyBatis-Plus 生成
    private Long id;

    private String title;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
