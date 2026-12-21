# 架构与设计取舍

这份文档回答两个问题：**它是怎么分层的**，以及**每个关键决定为什么这么选**。
相比分层本身，更值得说清楚的是每个关键决定背后的取舍。

---

## 一、分层

```mermaid
flowchart TB
    A["接入层<br/>ChatController · SSE · 统一异常"] --> B
    B["编排层<br/>AgentService<br/>会话 · 持久化 · 异步提交 · 限流"] --> C
    C["决策层<br/>AgentLoop<br/>ReAct 循环 · 工具调度 · 取消检查点"] --> D
    C --> E
    D["模型层<br/>LlmClient<br/>OpenAiCompatibleClient / MockLlmClient"] --> G["外部模型 API"]
    E["工具层<br/>ToolRegistry · ToolSchemaGenerator · ToolExecutor"] --> F
    F["业务层<br/>OpsTools（普通 Spring Bean）"] --> H["MySQL / Redis"]
    B --> H
```

依赖方向是**单向向下**的：上层知道下层，下层不知道上层。

有两个地方特意做了"反向隔离"：

- `llm` 包不依赖 `tool` 包。`LlmRequest.toolSpecs` 是 `List<Map>` 而不是 `List<ToolDefinition>`，
  因为 llm 只需要"一段 JSON"，它不该关心工具是怎么被扫描出来的。
- `ops` 包不依赖 `agent` 包。`OpsTools` 完全不知道 Agent 的存在，它就是个 Service。

---

## 二、一次完整请求的时序

```mermaid
sequenceDiagram
    participant FE as 浏览器
    participant C as ChatController
    participant S as AgentService
    participant L as AgentLoop
    participant M as LlmClient
    participant T as ToolExecutor
    participant DB as MySQL/H2

    FE->>C: POST /api/chat/ask
    C->>S: ask(sessionId, message)
    S->>DB: 存 user 消息
    S->>S: 组装 system + 历史 + 本次输入
    S-->>C: {taskId, sessionId}
    C-->>FE: 立即返回
    S->>L: 虚拟线程异步执行 run(task, messages)

    FE->>C: GET /api/chat/stream/{taskId}
    C->>S: subscribe(taskId)
    S-->>FE: SseEmitter（先补发 backlog）

    loop 最多 maxSteps 轮
        L->>L: 检查取消标志
        L->>FE: event: step
        L->>M: chat(messages, tools)
        M-->>L: 流式 delta
        L->>FE: event: delta（逐个 token）
        M-->>L: tool_calls
        alt 没有 tool_calls
            L-->>S: return 最终回答
            S->>DB: 存 assistant 消息
            S->>FE: event: done
        else 有 tool_calls
            L->>FE: event: tool_call
            L->>T: 并行执行（虚拟线程）
            T->>DB: 查业务数据
            T-->>L: ToolResult
            L->>DB: 写 tool_call_log
            L->>FE: event: tool_result
            L->>L: 结果回填 messages，进入下一轮
        end
    end
```

---

## 三、三个核心抽象

| 抽象 | 位置 | 一句话 | 它挡住的变化 |
|---|---|---|---|
| `LlmClient` | `llm/` | 谁产生 tool_calls 不重要 | 换厂商、换模型、Mock、本地部署 |
| `ToolDefinition` | `tool/` | 一个工具 = 元信息 + Schema + 可反射调用 | 工具数量增长、工具来源变化 |
| `AgentEvent` | `agent/` | 过程要可观察，不能只有最终答案 | 换传输方式（SSE → WebSocket）不用改上层 |

这三个抽象撑起了整个项目。其余所有类都是它们的实现细节或配套。

---

## 四、8 个设计决策

### 1. 手写 OpenAI 客户端，而不是用 Spring AI

| | 手写（本项目） | Spring AI 2.x |
|---|---|---|
| 代码量 | 约 250 行 | 0 行 |
| 你能看到 | 完整请求 JSON、SSE 分片、tool_calls 拼接 | 全部被 `ChatClient` 抽象掉 |
| 出错时 | 一眼看出是哪个分片的问题 | 得先去读框架源码 |

**为什么这么选**：这个项目的目标是**把流式协议做透明**，而不是**最快交付**。
`StreamAccumulator` 那 150 行如果交给框架，就看不到流式工具调用是怎么拼出来的 ——
而这恰恰是最容易出 bug 的地方。

**代价**：没有重试、没有熔断、没有多模型负载均衡、没有结构化输出。
真做业务应该用框架（或者至少抄一套它们的容错逻辑）。

**补充**：Spring AI 的 `ChatClient` 抽象在对话层面很好用，但 tool_calls 的拼接细节被藏起来了；
手写一遍客户端，才能搞清楚 arguments 为什么要按 index 累加。

### 2. SSE 而不是 WebSocket

LLM 的输出是**单向流**：服务端一直推，客户端只在开始时发一次请求。
WebSocket 是全双工，用在这里属于杀鸡用牛刀，还要自己处理心跳、重连、消息分片。

SSE 的优势：浏览器原生 `EventSource`、自动重连、纯 HTTP（过网关、过代理都省心）。
代价：只能 GET、不能带自定义 header、二进制不友好（我们要传的是 JSON，无所谓）。

### 3. 注解 + 反射自动注册，而不是手写 JSON Schema

手写的话，加一个工具要改两处，而且 Schema 和 Java 签名迟早不同步。
自动生成的代价是：**Schema 表达力受限于 Java 类型**（比如无法表达 `oneOf`、嵌套对象约束）。

本项目用"生成 + 启动即校验"来对冲：参数漏写注解、工具重名，启动直接失败，
不会拖到模型真调用时才炸。

### 4. "提交 + 订阅"两段式，而不是一个流式接口

一个接口也能做（把问题塞进 SSE 的 query 参数），但那样：

- URL 会被长文本撑爆
- 没法用 POST body
- 取消、重试都没有干净的挂载点

两段式的代价是多一次往返，收益是拿到了 `taskId` 这个**稳定的引用** ——
取消、重连、查状态、做审计，全都靠它。

### 5. 协作式取消（标志位 + 检查点），而不是 `Thread.interrupt()`

`interrupt()` 会在任意位置打断线程，可能让数据库连接不关、事务不回滚。
本项目用 `AtomicBoolean` + 三个检查点（每步开头 / 流式回调 / 流结束），
只在安全的地方停。

代价：如果某个工具自身卡住 10 秒，取消最多要等它超时（有 `toolTimeoutSeconds` 兜底）。

### 6. 失败返回 `ToolResult.fail`，而不是抛异常

工具失败是**预期内**的情况（参数错、查不到数据、下游超时）。
把失败信息回填给模型，它有机会自我修正 —— 这比让整轮对话 500 有价值得多。

真正该抛异常的是**不可恢复**的错误：模型服务返回 401、任务被取消。

### 7. H2 默认，而不是"请先装 MySQL"

一个开源项目最大的敌人是“跑不起来”。H2 内存库 + 启动自动建表 + 演示数据，
让 `git clone && mvn package && java -jar` 三步就能看到效果。

代价：H2 和 MySQL 有语法差异（用 `MODE=MySQL` 缓解），SQL 要在两套上各验一遍。
所以 `schema-mysql.sql` 是单独维护的，不是自动生成的。

### 8. 关键词检索，而不是向量库

`searchRunbook` 用的是 `LIKE`。为什么不上 embedding + 向量检索？

因为这个项目要展示的是**"先查资料再下结论"这个行为模式**，不是检索算法本身。
上一套向量库，代码量翻倍，可读性下降，而能多讲的东西只有"我用过 pgvector"。

想加 RAG 的话，可以在此基础上接入向量检索。

---

## 五、任务状态机

```
        创建
         │
         ▼
    ┌─────────┐  正常结束   ┌──────────┐
    │ RUNNING │───────────>│ FINISHED │
    └─────────┘            └──────────┘
         │  用户取消 / 异常
         ├──────────────────> CANCELLED / FAILED
         │
         └── 任务完成后保留 10 分钟，供前端补发事件，之后被定时清理
```

`AgentTask` 里只有两个状态位：`cancelled`（用户意图）和 `finished`（执行结果）。
没有引入完整状态机，因为状态数太少，加了反而是噪音。

---

## 六、失败处理矩阵

| 失败点 | 表现 | 处理方式 | 用户看到 |
|---|---|---|---|
| 模型未配置 Key | `LlmException` | AgentLoop 抛出 → AgentService 捕获 | `error` 事件，提示去配 Key |
| 模型返回 401/429 | `LlmException`（带状态码和响应体） | 同上 | 明确的服务端错误 |
| 流中断 / 网络抖动 | `IOException` | 包装成 `LlmException` | `error` 事件 |
| 工具参数缺失 | `ToolArgumentException` | 转 `ToolResult.fail` | 模型看到"缺少 host"，自己重试 |
| 工具参数非法 JSON | `JsonProcessingException` | 转 `ToolResult.fail` | 同上 |
| 工具执行超时 | `TimeoutException` | `future.cancel(true)` + fail | 模型看到"超时"，可能换个思路 |
| 工具抛异常 | `InvocationTargetException` | 解包 cause 转 fail | 同上 |
| 模型幻觉不存在的工具 | 查表 miss | `ToolResult.fail` + 列出可用工具 | 模型通常会改用正确的名字 |
| 用户取消 | `TaskCancelledException` | 不发 done 内容，发 `done(cancelled=true)` | "已取消"，且不写入 assistant 消息 |
| 前端断开 | `emitter.send` 抛异常 | 摘除该 emitter，不影响其它订阅者 | — |
| 死循环 | 到达 `maxSteps` | 强制收尾并返回提示 | "已达到最大步数" |
| 限流超限 | `RateLimitException` | 429 + 提示 | 明确的重试提示 |

---

## 七、并发模型

**虚拟线程用在哪：**

1. `AgentService.ask` 把整个 Agent 任务提交到 `newVirtualThreadPerTaskExecutor()`
2. `ToolExecutor` 把单次工具调用再提交一次（这样才有超时控制）
3. `AgentLoop.executeTools` 并行扇出同一轮的多个工具调用

**为什么适合虚拟线程**：Agent 的耗时几乎全是阻塞等待（等模型、等数据库、等 HTTP）。
这类负载下，虚拟线程用几百个平台线程就能撑住几千个并发任务，
不需要像线程池那样精调核心数。

**但虚拟线程不是银弹**，它只解决"线程不够用"，不解决"下游扛不住"。
真要提高并发，还得加：信号量限制对下游的并发、连接池大小、限流。

**需要注意的点：**

- 不要用 `synchronized` 包住阻塞调用（会 pin 住载体线程）。本项目里
  `TaskStream` 确实用了 `synchronized`，但临界区只有内存操作和 `send`，没有阻塞 IO。
- `ThreadLocal` 在虚拟线程里每个线程一份，数量一多内存会涨。本项目没用 ThreadLocal。

**这里的上限在哪**：`tasks` 是 JVM 内存 Map，单机几万任务没问题；多实例部署会丢状态。
生产环境应该把 `taskId → 状态/事件流` 放到 Redis Streams 或消息队列里。

---

## 八、可扩展的地方

| 想加什么 | 改哪里 |
|---|---|
| 新工具 | 在任意 `@Component` 里加一个 `@Tool` 方法，零配置 |
| 换模型厂商 | 改 `application.yml` 的 `base-url` / `model` |
| 换传输方式 | 实现一个新的 `TaskStream` 等价物，`AgentEvent` 不用动 |
| 加鉴权 | `ChatController` 前面加 Filter/Interceptor，`AgentService.ask` 里取用户身份 |
| 加多租户配额 | `RateLimiter.check(key)` 的 key 换成 `userId` |
| 加评测 | 接入评测集，统计工具调用准确率与端到端成功率 |
| 上生产 | 任务状态外置 + 限流 + 鉴权 + 幂等 + 观测 |
