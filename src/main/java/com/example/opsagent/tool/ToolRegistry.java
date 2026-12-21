package com.example.opsagent.tool;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;
import org.springframework.util.ClassUtils;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 工具注册表：启动时扫一遍所有 Bean，把 @Tool 方法收集起来。
 *
 * <p>为什么不手动 register：加一个工具要改两处（工具类 + 注册代码），早晚会漏。
 * 自动扫描让"新增工具"变成纯粹地加方法，这是可维护性的关键。
 *
 * <p><b>注意扫描时机</b>：这里实现的是 {@link SmartInitializingSingleton}，
 * 而不是把扫描写在构造器里。原因是构造器里调 applicationContext.getBean()
 * 会强行触发其它 Bean 的创建，很容易和依赖本注册表的 AgentLoop 形成循环依赖
 * （这个坑我在开发时踩过一次，Spring 会直接报 "form a cycle"）。
 *
 * <p>afterSingletonsInstantiated 在所有单例都创建完之后才执行，
 * 此时 getBean 只是取现成的对象，不会有任何副作用。
 * 而它同样发生在容器启动完成之前 —— 所以"启动即校验"的效果保留了：
 * 参数漏写注解、工具重名，照样启动就报错。
 */
@Slf4j
@Component
public class ToolRegistry implements SmartInitializingSingleton {

    private final ApplicationContext applicationContext;
    private final Map<String, ToolDefinition> tools = new LinkedHashMap<>();

    public ToolRegistry(ApplicationContext applicationContext) {
        this.applicationContext = applicationContext;
    }

    @Override
    public void afterSingletonsInstantiated() {
        // @Service / @Repository / @Controller 都是 @Component 的派生注解，一次能扫到
        for (String beanName : applicationContext.getBeanNamesForAnnotation(Component.class)) {
            registerBean(applicationContext.getBean(beanName));
        }
        log.info("工具注册完成，共 {} 个: {}", tools.size(), tools.keySet());
    }

    private void registerBean(Object bean) {
        Class<?> clazz = ClassUtils.getUserClass(bean);   // 剥掉 CGLIB 代理，拿到真实类
        Method[] methods = clazz.getDeclaredMethods();
        Arrays.sort(methods, Comparator.comparing(Method::getName));   // 固定顺序，便于对比和测试

        for (Method method : methods) {
            Tool annotation = method.getAnnotation(Tool.class);
            if (annotation == null) {
                continue;
            }
            String name = annotation.name().isBlank() ? method.getName() : annotation.name();

            ToolDefinition exists = tools.get(name);
            if (exists != null) {
                throw new IllegalStateException("工具名重复: " + name
                        + "，冲突位置：" + exists.method() + " 和 " + method);
            }

            tools.put(name, new ToolDefinition(name, annotation.description(), annotation.risk(),
                    bean, method, parseParams(method)));
        }
    }

    private List<ParamMeta> parseParams(Method method) {
        Parameter[] parameters = method.getParameters();
        List<ParamMeta> metas = new ArrayList<>(parameters.length);
        for (Parameter parameter : parameters) {
            ToolParam annotation = parameter.getAnnotation(ToolParam.class);
            if (annotation == null) {
                throw new IllegalStateException("@Tool 方法 " + method.getName()
                        + " 的参数 " + parameter.getName() + " 缺少 @ToolParam 注解");
            }
            metas.add(new ParamMeta(annotation.name(), annotation.description(),
                    annotation.required(), parameter.getType()));
        }
        return metas;
    }

    public Collection<ToolDefinition> all() {
        return tools.values();
    }

    public Optional<ToolDefinition> find(String name) {
        return Optional.ofNullable(tools.get(name));
    }

    public List<String> names() {
        return new ArrayList<>(tools.keySet());
    }

    /** 直接可塞进请求体的 tools 数组 */
    public List<Map<String, Object>> openAiSpecs() {
        return tools.values().stream().map(ToolDefinition::toOpenAiSpec).toList();
    }
}
