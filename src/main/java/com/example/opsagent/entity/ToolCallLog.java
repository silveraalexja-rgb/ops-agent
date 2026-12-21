package com.example.opsagent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 工具调用流水。
 *
 * <p>这张表是"可观测性"的最小实现。有了它你才能回答：
 * 哪个工具最慢、失败率多少、模型最爱调哪个工具、一次排查平均调几次工具。
 * 工具调用成功率、平均耗时这类指标，就是从这里汇总出来的。
 */
@Data
@TableName("tool_call_log")
public class ToolCallLog {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /** 一次用户提问对应一个 taskId，一次提问里可能调多次工具 */
    private String taskId;

    private Long sessionId;

    private String toolName;

    private String arguments;

    private String output;

    private Boolean success;

    private Integer costMs;

    private LocalDateTime createdAt;
}
