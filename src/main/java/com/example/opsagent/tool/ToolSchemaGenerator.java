package com.example.opsagent.tool;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 由 Java 方法签名生成 JSON Schema。
 *
 * <p>这是整个工具层里最值得看的一个类：有了它，你新增工具时
 * 只需要在方法上写注解，Schema 自动出来，不用手写一坨 JSON。
 *
 * <p>生成的格式（JSON Schema 的 object 子集）：
 * <pre>
 * {
 *   "type": "object",
 *   "properties": {
 *     "host":    {"type": "string",  "description": "主机名"},
 *     "minutes": {"type": "integer", "description": "时间范围"}
 *   },
 *   "required": ["host"]
 * }
 * </pre>
 */
public final class ToolSchemaGenerator {

    private ToolSchemaGenerator() {
    }

    public static Map<String, Object> build(ToolDefinition def) {
        Map<String, Object> properties = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();

        for (ParamMeta p : def.params()) {
            Map<String, Object> schema = forType(p.type());
            schema.put("description", p.description());
            properties.put(p.name(), schema);
            if (p.required()) {
                required.add(p.name());
            }
        }

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("type", "object");
        root.put("properties", properties);
        root.put("required", required);
        return root;
    }

    /**
     * Java 类型 -> JSON Schema 类型。
     * 只覆盖工具参数常见的类型；遇到不认识的统一按 string 处理，
     * 宁可让模型传字符串、后面转换失败报错，也不要启动时就崩。
     */
    public static Map<String, Object> forType(Class<?> type) {
        if (type.isEnum()) {
            Map<String, Object> schema = obj("type", "string");
            List<String> names = new ArrayList<>();
            for (Object constant : type.getEnumConstants()) {
                names.add(String.valueOf(constant));
            }
            schema.put("enum", names);
            return schema;
        }
        if (type == String.class || type == char.class || type == Character.class) {
            return obj("type", "string");
        }
        if (type == int.class || type == Integer.class || type == long.class || type == Long.class
                || type == short.class || type == Short.class) {
            return obj("type", "integer");
        }
        if (type == double.class || type == Double.class || type == float.class || type == Float.class
                || type == BigDecimal.class) {
            return obj("type", "number");
        }
        if (type == boolean.class || type == Boolean.class) {
            return obj("type", "boolean");
        }
        if (type.isArray() || List.class.isAssignableFrom(type)) {
            Map<String, Object> schema = obj("type", "array");
            schema.put("items", obj("type", "string"));
            return schema;
        }
        return obj("type", "string");
    }

    private static Map<String, Object> obj(String k1, Object v1) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put(k1, v1);
        return map;
    }
}
