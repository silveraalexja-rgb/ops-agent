package com.example.opsagent.web;

/**
 * 提问请求体。
 *
 * @param sessionId 会话 ID。为空则自动新建一个会话
 * @param message   用户输入
 */
public record AskRequest(Long sessionId, String message) {
}
