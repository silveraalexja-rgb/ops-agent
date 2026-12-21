package com.example.opsagent.tool;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 描述工具方法的参数，用来生成 JSON Schema 里的 properties。
 *
 * <p>参数名默认取方法形参名 —— 但 Java 编译后形参名会丢，除非加 -parameters。
 * 为了不依赖编译参数，这里强制显式写名字，反而更清楚。
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface ToolParam {

    /** 参数名，会出现在 JSON Schema 的 properties 里，模型按这个名字传参 */
    String name();

    /** 参数说明，写给模型看 */
    String description();

    /** 是否必填。非必填的参数，模型可以不给 */
    boolean required() default true;
}
