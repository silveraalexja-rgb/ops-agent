package com.example.opsagent.tool;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 把某个 Spring Bean 的方法声明成一个"工具"。
 *
 * <p>你不需要写任何注册代码：应用启动时 ToolRegistry 会扫描所有 Bean，
 * 找到带 @Tool 的方法，读取下面的 description，再根据方法签名自动生成 JSON Schema。
 *
 * <p>description 是给<b>模型</b>看的，不是给人看的。写得好不好直接决定模型会不会调错，
 * 建议写清楚"做什么 + 什么时候用 + 返回什么"。
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Tool {

    /** 工具名，默认取方法名。模型看到的就是这个名字，改了会破坏历史会话 */
    String name() default "";

    /** 工具说明，写给模型看的，直接进 tools[].function.description */
    String description();

    /** 风险等级，默认只读 */
    RiskLevel risk() default RiskLevel.LOW;
}
