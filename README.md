# ops-agent

> 基于 ReAct 的 Java Agent 运行时，以运维排障场景作为工具集示例：模型自主决定调用哪些工具，平台负责执行工具、回填结果，并保证流程可靠、可观测。

技术栈：Java 21 / Spring Boot 3.5 / MyBatis-Plus / H2（默认）/ MySQL / Redis（可选）/ SSE

---

## 功能

| 能力 | 说明 |
|---|---|
| ReAct 主循环 | 含 `maxSteps` 兜底、3 个取消检查点 |
| 工具体系 | 注解自动注册 · JSON Schema 自动生成 · 参数校验 · 超时 · 异常兜底 · 输出截断 · 风险分级 |
| 流式输出 | 手写 OpenAI 兼容 SSE 客户端（含 tool_calls 分片拼接）→ 前端打字机渲染 |
| 多轮会话 | 上下文组装 + 按条数/字符双重裁剪 + 持久化 |
| 可观测性 | 工具调用流水表 + `/api/stats` + 单次任务 token 统计 |
| 可靠性 | 模型失败重试（已输出则放弃）· Redis 限流 + 内存降级 · 任务到期清理 |
| 单元测试 | 8 个，覆盖流式分片拼接与 Schema 生成 |

### 7 个工具

| 工具 | 风险 | 说明 |
|---|---|---|
| `listServers` | 只读 | 列出所有服务器 |
| `listServices` | 只读 | 列出某台服务器上部署的服务 |
| `getServerStatus` | 只读 | 查单台服务器的 CPU/内存/磁盘/状态 |
| `querySlowLogs` | 只读 | 查最近 N 分钟慢查询 |
| `searchRunbook` | 只读 | 按关键词检索运维手册 |
| `now` | 只读 | 当前时间 |
| `restartService` | **高危** | 重启服务，必须 `confirm=true` 才执行 |

`restartService` 是高危操作：它演示了“高危操作必须人工确认”这道闸门放在代码里，而不是只写在 prompt 里。

---

## 快速开始

**前置**：JDK 21+、Maven 3.9+。默认配置**不需要** MySQL、Redis、API Key：数据库用 H2 内存库，模型用内置的 `MockLlmClient`。

```bash
# 项目自带阿里云镜像的 Maven 配置
mvn -s settings.xml clean package

java -jar target/ops-agent-0.0.1-SNAPSHOT.jar
```

打开 <http://localhost:8080>，点输入框上方的示例问题，可以看到完整的 **分析 → 调工具 → 看结果 → 再分析 → 给出结论** 过程。

### 换成真实模型

```powershell
# Windows PowerShell
$env:DEEPSEEK_API_KEY = "sk-你的key"
java -jar target\ops-agent-0.0.1-SNAPSHOT.jar --agent.llm.provider=openai
```

```bash
# macOS / Linux
export DEEPSEEK_API_KEY="sk-你的key"
java -jar target/ops-agent-0.0.1-SNAPSHOT.jar --agent.llm.provider=openai
```

DeepSeek 使用的是 OpenAI 兼容协议；换通义、智谱、Kimi 或本地 vLLM，只需要改 `base-url` 和 `model`，客户端代码不用动。

### 配置切换

| 依赖 | 默认 | 怎么换 |
|---|---|---|
| 数据库 | H2 内存库，启动自动建表并灌演示数据 | `--spring.profiles.active=mysql` |
| 模型 | `MockLlmClient` 按脚本返回工具调用 | 配 `DEEPSEEK_API_KEY` + `--agent.llm.provider=openai` |
| Redis | 限流默认关闭；开了若连不上会自动降级为内存计数 | 装 Redis 即可，代码不用改 |

### 跑测试

```bash
mvn -s settings.xml test
```

8 个用例主要覆盖两处容易出错的地方：流式 `tool_calls` 的分片拼接（`StreamAccumulatorTest`）和方法签名到 JSON Schema 的映射（`ToolSchemaGeneratorTest`）。

---

## HTTP 接口

| 方法 | 路径 | 作用 |
|---|---|---|
| POST | `/api/sessions` | 新建会话 |
| POST | `/api/chat/ask` | 提交提问，立刻返回 `taskId`（答案走 SSE） |
| GET | `/api/chat/stream/{taskId}` | SSE 订阅，接收全部事件（支持断线补发） |
| POST | `/api/chat/cancel/{taskId}` | 取消正在执行的任务 |
| GET | `/api/sessions/{id}/messages` | 会话历史 |
| GET | `/api/tools` | 工具清单 + 自动生成的 JSON Schema |
| GET | `/api/health` | 当前使用的模型、注册的工具数 |
| GET | `/api/stats` | 工具调用次数、成功率、平均耗时 |

`/api/tools` 返回的是模型“看到的说明书”原文。

---

## 一次请求发生了什么

```
浏览器                 AgentService            AgentLoop              LlmClient          ToolExecutor
  │ POST /chat/ask         │                       │                      │                   │
  ├───────────────────────>│ 建任务、存用户消息      │                      │                   │
  │<── {taskId} ───────────┤ 提交虚拟线程 ─────────>│                      │                   │
  │                        │                       │ ① messages + tools   │                   │
  │ GET /stream/{taskId}   │                       ├─────────────────────>│                   │
  ├───────────────────────>│ 补发 backlog + 挂连接   │<── tool_calls ───────┤                   │
  │<── step / delta ───────┤                       │                      │                   │
  │<── tool_call ──────────┤                       │ ② 并行执行工具        │                   │
  │                        │                       ├─────────────────────────────────────>│
  │<── tool_result ────────┤                       │<── 结果 ──────────────────────────────┤
  │                        │                       │ ③ 结果回填 messages，回到 ①           │
  │<── done ───────────────┤<── 最终答案 ──────────┤                      │                   │
```

核心就是那个循环：**模型负责决策，代码负责把决策变成可靠的动作**。

---

## 目录结构

```
ops-agent/
├── pom.xml
├── settings.xml                  # 阿里云镜像，不污染全局 ~/.m2
├── docs/ARCHITECTURE.md          # 分层、时序与设计取舍
└── src/main/
    ├── java/com/example/opsagent/
    │   ├── OpsAgentApplication.java
    │   ├── llm/                  # 模型抽象：接口 + OpenAI 兼容客户端 + Mock 客户端
    │   │   ├── LlmClient.java
    │   │   ├── OpenAiCompatibleClient.java   # 流式请求 + SSE 解析
    │   │   ├── StreamAccumulator.java        # 把碎片拼成完整 tool_calls
    │   │   ├── MockLlmClient.java
    │   │   ├── ChatMsg.java / ToolCall.java / LlmRequest.java / LlmResponse.java
    │   │   └── LlmStreamListener.java / LlmUsage.java / LlmException.java
    │   ├── tool/                 # 工具层：注解 + 自动注册 + Schema 生成 + 执行
    │   │   ├── Tool.java / ToolParam.java / RiskLevel.java / ParamMeta.java
    │   │   ├── ToolDefinition.java
    │   │   ├── ToolRegistry.java             # 启动时扫描所有 @Tool
    │   │   ├── ToolSchemaGenerator.java      # 方法签名 -> JSON Schema
    │   │   ├── ToolExecutor.java             # 超时/校验/异常/截断
    │   │   ├── ToolResult.java / ToolArgumentException.java
    │   ├── agent/                # 编排层
    │   │   ├── AgentLoop.java                # ReAct 主循环
    │   │   ├── AgentService.java             # 会话/持久化/异步提交
    │   │   ├── AgentTask.java / TaskStream.java / AgentEvent.java
    │   │   └── TaskCancelledException.java
    │   ├── ops/OpsTools.java     # 业务工具（普通 Spring Bean，与 Agent 无关）
    │   ├── ratelimit/            # Redis 限流 + 内存降级
    │   ├── entity/ + mapper/     # MyBatis-Plus
    │   ├── config/               # AgentProperties + 虚拟线程池 + 客户端装配
    │   └── web/                  # Controller + 统一异常
    └── resources/
        ├── application.yml       # 所有可调参数（agent.*）
        ├── application-dev.yml   # H2
        ├── application-mysql.yml # MySQL
        ├── schema-h2.sql / data-h2.sql
        ├── schema-mysql.sql
        └── static/index.html     # 单页 demo，EventSource 消费 SSE
```

`src/test` 下有 8 个单元测试，覆盖流式分片拼接与 Schema 生成。

---

## 边界与演进方向

下面这些是 v1 有意保留在范围之外的部分：

- 历史上下文只回放自然语言，不回放 tool 消息
- 没有上下文自动摘要，只做了按条数 + 字符预算的裁剪
- 任务状态放在 JVM 内存里，多实例部署会丢（生产要放 Redis 或消息队列）
- `restartService` 是模拟的，没有接 SSH / K8s API
- 没有评测集
- 没有鉴权，部署到公网前需要补

---

## 文档

- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — 分层、时序与设计取舍
