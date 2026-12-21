package com.example.opsagent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.opsagent.entity.ChatSession;

/**
 * 继承 BaseMapper 就自动拥有 insert / selectById / selectList / updateById 等常用方法，
 * 一行 SQL 都不用写。复杂的再自己写方法 + XML 或 @Select。
 */
public interface ChatSessionMapper extends BaseMapper<ChatSession> {
}
