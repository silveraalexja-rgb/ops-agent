package com.example.opsagent;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 启动类。
 *
 * <p>这个项目的定位：一个"能读懂"的 Agent 运行时。
 * 它不追求功能多，只追求每一层都薄、都透明，你能顺着调用链一路看下去。
 *
 * <p>建议的阅读顺序见 docs/CODE_TOUR.md。
 */
@SpringBootApplication
@EnableScheduling             // 定时清理已完成的 Agent 任务，防止内存无限增长
@ConfigurationPropertiesScan  // 扫描 @ConfigurationProperties，绑定 agent.* 配置
@MapperScan("com.example.opsagent.mapper")  // MyBatis-Plus 的 Mapper 接口
public class OpsAgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(OpsAgentApplication.class, args);
    }
}
