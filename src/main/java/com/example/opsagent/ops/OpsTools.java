package com.example.opsagent.ops;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.opsagent.entity.Runbook;
import com.example.opsagent.entity.ServerInfo;
import com.example.opsagent.entity.SlowLog;
import com.example.opsagent.mapper.RunbookMapper;
import com.example.opsagent.mapper.ServerInfoMapper;
import com.example.opsagent.mapper.SlowLogMapper;
import com.example.opsagent.tool.RiskLevel;
import com.example.opsagent.tool.Tool;
import com.example.opsagent.tool.ToolParam;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 工具集：Agent 能"看见"和"操作"的真实世界。
 *
 * <p>注意这个类里<b>没有任何 Agent 相关的代码</b>：没有 prompt、没有循环、没有模型调用。
 * 它就是一个普通的 Spring Service。
 * 这正是好的工具设计 —— 工具只管做好自己的事，怎么被调用是别人的事。
 *
 * <p>你新增工具只需要三步：
 * <ol>
 *   <li>写一个 public 方法；</li>
 *   <li>加 @Tool 说明它做什么；</li>
 *   <li>给每个参数加 @ToolParam。</li>
 * </ol>
 * 启动后 /api/tools 就能看到它的 JSON Schema，模型也能调用它了。不用改任何注册代码。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OpsTools {

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final ServerInfoMapper serverInfoMapper;
    private final SlowLogMapper slowLogMapper;
    private final RunbookMapper runbookMapper;

    // ------------------------------------------------------------------
    // 只读工具
    // ------------------------------------------------------------------

    @Tool(name = "listServers",
            description = "列出所有已登记的服务器，包含主机名、用途和健康状态。用户没有指明具体机器时，先调用这个。")
    public String listServers() {
        List<ServerInfo> servers = serverInfoMapper.selectList(null);
        if (servers.isEmpty()) {
            return "当前没有任何已登记的服务器。";
        }
        return servers.stream()
                .map(s -> "- %s（%s）状态=%s CPU=%d%% 内存=%d%%".formatted(
                        s.getHost(), s.getName(), s.getStatus(), s.getCpu(), s.getMem()))
                .collect(Collectors.joining("\n", "共 " + servers.size() + " 台服务器：\n", ""));
    }
    @Tool(description = "列出指定服务器上部署的所有服务名及运行状态。")
    public String listServices(
            @ToolParam(name = "host", description = "服务器主机名，例如 checkout-01") String host) {

        ServerInfo server = serverInfoMapper.selectById(host);
        if (server == null) {
            throw new IllegalArgumentException("没有找到主机 " + host);
        }
        return Arrays.stream(server.getServices().split(","))
                .map(s -> "- " + s.trim() + " : RUNNING")
                .collect(Collectors.joining("\n"));
    }

    @Tool(description = "查询指定服务器的实时状态，返回 CPU、内存、磁盘使用率、健康状态和部署的服务列表。")
    public String getServerStatus(
            @ToolParam(name = "host", description = "服务器主机名，例如 checkout-01") String host) {

        ServerInfo server = serverInfoMapper.selectById(host);
        if (server == null) {
            // 抛异常会被 ToolExecutor 转成"工具执行失败"，模型能看到原因并改用 listServers
            throw new IllegalArgumentException("没有找到主机 " + host + "，请先调用 listServers 确认主机名");
        }
        return """
                主机: %s（%s）
                状态: %s
                CPU: %d%%
                内存: %d%%
                磁盘: %d%%
                部署服务: %s
                采集时间: %s
                """.formatted(server.getHost(), server.getName(), server.getStatus(),
                server.getCpu(), server.getMem(), server.getDisk(), server.getServices(),
                server.getUpdatedAt() == null ? "-" : server.getUpdatedAt().format(TIME_FORMAT));
    }

    @Tool(description = "查询指定服务器最近 N 分钟的慢查询日志，按耗时从高到低返回 SQL 文本和耗时。")
    public String querySlowLogs(
            @ToolParam(name = "host", description = "服务器主机名，例如 checkout-01") String host,
            @ToolParam(name = "minutes", description = "查询最近多少分钟，默认 30", required = false) Integer minutes) {

        int range = (minutes == null || minutes <= 0) ? 30 : minutes;
        LocalDateTime since = LocalDateTime.now().minusMinutes(range);

        List<SlowLog> logs = slowLogMapper.selectList(new LambdaQueryWrapper<SlowLog>()
                .eq(SlowLog::getHost, host)
                .ge(SlowLog::getCreatedAt, since)
                .orderByDesc(SlowLog::getCostMs)
                .last("LIMIT 10"));

        if (logs.isEmpty()) {
            return "最近 " + range + " 分钟 " + host + " 没有慢查询记录。";
        }
        String body = logs.stream()
                .map(l -> "- [%d ms] %s".formatted(l.getCostMs(), l.getSqlText()))
                .collect(Collectors.joining("\n"));
        return "最近 %d 分钟 %s 共 %d 条慢查询（按耗时降序）：\n%s"
                .formatted(range, host, logs.size(), body);
    }

    @Tool(description = "按关键词检索运维手册（Runbook），返回标准处置步骤。排查问题前建议先查手册，再下结论。")
    public String searchRunbook(
            @ToolParam(name = "keyword", description = "关键词，例如 CPU、OOM、连接池") String keyword) {

        List<Runbook> docs = runbookMapper.selectList(new LambdaQueryWrapper<Runbook>()
                .like(Runbook::getKeyword, keyword)
                .or()
                .like(Runbook::getTitle, keyword)
                .last("LIMIT 2"));

        if (docs.isEmpty()) {
            return "没有检索到和「" + keyword + "」相关的运维手册。";
        }
        return docs.stream()
                .map(d -> "【" + d.getTitle() + "】\n" + d.getContent())
                .collect(Collectors.joining("\n\n"));
    }

    @Tool(description = "获取当前时间，格式 yyyy-MM-dd HH:mm:ss。排查与时间相关的问题时使用。")
    public String now() {
        return LocalDateTime.now().format(TIME_FORMAT);
    }

    // ------------------------------------------------------------------
    // 高危工具
    // ------------------------------------------------------------------

    /**
     * 演示"高危操作必须人工确认"。
     *
     * <p>关键在于：这道闸门在<b>代码里</b>，不在 prompt 里。
     * prompt 里的"请不要重启"随时可能被用户的诱导话术绕过，
     * 而这里的 if 语句不会。这是 Agent 安全的底线思维。
     */
    @Tool(name = "restartService", risk = RiskLevel.HIGH,
            description = "重启指定服务器上的某个服务。属于高危操作，必须由用户明确要求，且调用时传 confirm=true 才会真正执行。")
    public String restartService(
            @ToolParam(name = "host", description = "服务器主机名") String host,
            @ToolParam(name = "service", description = "服务名，例如 checkout-api") String service,
            @ToolParam(name = "confirm", description = "确认执行，必须传 true", required = false) Boolean confirm) {

        if (!Boolean.TRUE.equals(confirm)) {
            return "已拒绝：restartService 属于高危操作，需要显式传入 confirm=true。"
                    + "请先向用户说明「重启会中断正在处理的请求」，得到明确同意后再调用。";
        }
        log.warn("执行高危操作：重启 {} 上的 {}", host, service);
        return "（演示环境）已对 %s 上的 %s 下发重启指令，预计 30 秒内恢复。"
                .formatted(host, service);
    }
}
