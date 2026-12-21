package com.example.opsagent.tool;

/**
 * 一个工具参数的元信息，注册时从 @ToolParam 解析出来。
 *
 * @param name        参数名
 * @param description 说明
 * @param required    是否必填
 * @param type        Java 类型，生成 Schema 和做参数转换都要用
 */
public record ParamMeta(String name, String description, boolean required, Class<?> type) {
}
