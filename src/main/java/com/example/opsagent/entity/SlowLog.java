package com.example.opsagent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 慢查询日志（演示数据）。
 *
 * <p>字段名用 sqlText 而不是 sql：sql 在很多库里是保留字/易冲突，
 * 映射到列 sql_text 更安全。
 */
@Data
@TableName("slow_log")
public class SlowLog {

    @TableId(type = IdType.INPUT)
    private Long id;

    private String host;

    private String sqlText;

    private Integer costMs;

    private LocalDateTime createdAt;
}
