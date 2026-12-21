package com.example.opsagent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 服务器信息（业务数据，工具真正要查的东西）。
 *
 * <p>注意主键是 host 字符串而不是自增 ID：
 * 用 @TableId(type = IdType.INPUT) 告诉 MyBatis-Plus "主键我自己给，你别生成"。
 */
@Data
@TableName("server_info")
public class ServerInfo {

    @TableId(type = IdType.INPUT)
    private String host;

    private String name;

    /** CPU 使用率 % */
    private Integer cpu;

    /** 内存使用率 % */
    private Integer mem;

    /** 磁盘使用率 % */
    private Integer disk;

    /** HEALTHY / DEGRADED / DOWN */
    private String status;

    /** 逗号分隔的服务名 */
    private String services;

    private LocalDateTime updatedAt;
}
