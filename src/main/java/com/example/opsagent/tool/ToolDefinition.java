package com.example.opsagent.tool;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 一个已注册的工具：方法的元信息 + 怎么翻译成 OpenAI 协议 + 怎么调用它。
 *
 * @param name        工具名（模型看到的名字）
 * @param description 说明
 * @param risk        风险等级
 * @param target      方法所属的 Spring Bean
 * @param method      方法本身
 * @param params      参数元信息，顺序和方法形参一致
 */
public record ToolDefinition(String name,
                             String description,
                             RiskLevel risk,
                             Object target,
                             Method method,
                             List<ParamMeta> params) {

    /**
     * 翻译成请求体里 tools 数组的一个元素。
     * 这段 JSON 就是"工具说明书"，模型完全靠它决定调不调、怎么传参。
     */
    public Map<String, Object> toOpenAiSpec() {
        Map<String, Object> function = new LinkedHashMap<>();
        function.put("name", name);
        function.put("description", description);
        function.put("parameters", ToolSchemaGenerator.build(this));

        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("type", "function");
        spec.put("function", function);
        return spec;
    }

    /** 用反射真正执行一次 */
    public Object call(Object[] args) throws Exception {
        method.setAccessible(true);
        return method.invoke(target, args);
    }
}
