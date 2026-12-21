package com.example.opsagent.tool;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证"方法签名 -> JSON Schema"这条转换链。
 *
 * <p>为什么要测：Schema 是模型理解工具的唯一入口。
 * 它错了不会报错，只会表现成"模型老是传错参数"、
 * "模型不知道有这个可选参数" —— 这种问题极难排查。
 */
class ToolSchemaGeneratorTest {

    @Test
    @DisplayName("必填参数进 required，可选参数不进")
    @SuppressWarnings("unchecked")
    void shouldMarkRequiredCorrectly() throws Exception {
        Method method = SampleTools.class.getMethod("querySlowLogs", String.class, Integer.class);

        ToolDefinition definition = new ToolDefinition(
                "querySlowLogs",
                "查询慢查询日志",
                RiskLevel.LOW,
                new SampleTools(),
                method,
                List.of(
                        new ParamMeta("host", "主机名", true, String.class),
                        new ParamMeta("minutes", "分钟数", false, Integer.class)));

        Map<String, Object> schema = ToolSchemaGenerator.build(definition);

        assertEquals("object", schema.get("type"));

        Map<String, Object> properties = (Map<String, Object>) schema.get("properties");
        assertEquals(Map.of("type", "string", "description", "主机名"), properties.get("host"));
        // Integer 应该被映射成 integer，而不是 string
        assertEquals("integer", ((Map<String, Object>) properties.get("minutes")).get("type"));

        List<String> required = (List<String>) schema.get("required");
        assertTrue(required.contains("host"));
        assertFalse(required.contains("minutes"));
    }

    @Test
    @DisplayName("boolean 与 List 要映射成正确的 JSON 类型")
    void shouldMapPrimitiveTypes() {
        assertEquals("boolean", ToolSchemaGenerator.forType(boolean.class).get("type"));
        assertEquals("boolean", ToolSchemaGenerator.forType(Boolean.class).get("type"));
        assertEquals("integer", ToolSchemaGenerator.forType(long.class).get("type"));
        assertEquals("number", ToolSchemaGenerator.forType(Double.class).get("type"));
        assertEquals("array", ToolSchemaGenerator.forType(List.class).get("type"));
    }

    @Test
    @DisplayName("枚举要生成 enum 候选值，模型才知道能填哪些")
    @SuppressWarnings("unchecked")
    void shouldGenerateEnumCandidates() {
        Map<String, Object> schema = ToolSchemaGenerator.forType(RiskLevel.class);
        assertEquals("string", schema.get("type"));
        assertEquals(List.of("LOW", "HIGH"), schema.get("enum"));
    }

    @Test
    @DisplayName("toOpenAiSpec 要包成 {type:function, function:{...}} 协议结构")
    @SuppressWarnings("unchecked")
    void shouldWrapAsOpenAiSpec() throws Exception {
        Method method = SampleTools.class.getMethod("querySlowLogs", String.class, Integer.class);
        ToolDefinition definition = new ToolDefinition(
                "querySlowLogs", "查询慢查询日志", RiskLevel.LOW,
                new SampleTools(), method,
                List.of(new ParamMeta("host", "主机名", true, String.class)));

        Map<String, Object> spec = definition.toOpenAiSpec();

        assertEquals("function", spec.get("type"));
        Map<String, Object> function = (Map<String, Object>) spec.get("function");
        assertEquals("querySlowLogs", function.get("name"));
        assertEquals("查询慢查询日志", function.get("description"));
        assertTrue(function.get("parameters") instanceof Map);
    }

    /** 只用来提供 Method 元数据的夹具类，不会被实例化调用 */
    static class SampleTools {
        public String querySlowLogs(String host, Integer minutes) {
            return "";
        }
    }
}
