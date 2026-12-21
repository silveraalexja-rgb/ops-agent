package com.example.opsagent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 运维手册条目（Runbook）。
 *
 * <p>这就是本项目的"知识库"，只不过用了最朴素的关键词检索，
 * 没有上向量库。原因：在演示项目里，向量检索带来的复杂度远大于收益，
 * 而"检索"这个动作本身（让模型先查手册再下结论）才是要展示的东西。
 */
@Data
@TableName("runbook")
public class Runbook {

    @TableId(type = IdType.INPUT)
    private Long id;

    private String keyword;

    private String title;

    private String content;
}
