package com.example.opsagent.web;

import com.example.opsagent.entity.ToolCallLog;
import com.example.opsagent.mapper.ToolCallLogMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 工具调用的运行统计。
 *
 * <p>这个接口存在的意义，是让"Agent 效果如何"这个问题有数据可答：
 * 工具调用成功率、平均耗时、调用次数都从这里查看。
 *
 * <p>数据直接访问 <a href="http://localhost:8080/api/stats">/api/stats</a>。
 *
 * <p>实现上刻意用 Java 聚合而不是 SQL GROUP BY：
 * 演示数据量很小，Java 版本能在 H2 和 MySQL 上表现完全一致，
 * 不用为了两种数据库方言写两套 SQL。数据量大了再换成 SQL 聚合。
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class StatsController {

    private final ToolCallLogMapper toolCallLogMapper;

    @GetMapping("/stats")
    public Map<String, Object> stats() {
        List<ToolCallLog> logs = toolCallLogMapper.selectList(null);

        long total = logs.size();
        long success = logs.stream().filter(l -> Boolean.TRUE.equals(l.getSuccess())).count();
        double avgCost = logs.stream()
                .mapToInt(l -> l.getCostMs() == null ? 0 : l.getCostMs())
                .average().orElse(0);

        Map<String, List<ToolCallLog>> grouped = logs.stream()
                .collect(Collectors.groupingBy(ToolCallLog::getToolName, LinkedHashMap::new, Collectors.toList()));

        List<Map<String, Object>> tools = new ArrayList<>();
        for (Map.Entry<String, List<ToolCallLog>> entry : grouped.entrySet()) {
            List<ToolCallLog> rows = entry.getValue();
            long ok = rows.stream().filter(r -> Boolean.TRUE.equals(r.getSuccess())).count();
            double avg = rows.stream()
                    .mapToInt(r -> r.getCostMs() == null ? 0 : r.getCostMs())
                    .average().orElse(0);

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", entry.getKey());
            item.put("calls", rows.size());
            item.put("successRate", percent(ok, rows.size()));
            item.put("avgCostMs", Math.round(avg));
            tools.add(item);
        }
        tools.sort(Comparator.comparingLong((Map<String, Object> m) ->
                ((Number) m.get("calls")).longValue()).reversed());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("totalCalls", total);
        result.put("successRate", percent(success, total));
        result.put("avgCostMs", Math.round(avgCost));
        result.put("tools", tools);
        return result;
    }

    /** 返回百分比，保留两位小数 */
    private static double percent(long part, long total) {
        if (total <= 0) {
            return 0.0;
        }
        return Math.round(part * 10000.0 / total) / 100.0;
    }
}
