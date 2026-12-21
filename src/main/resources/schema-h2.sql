-- ============================================================
-- H2 建表脚本（dev profile 自动执行）
-- 用 MODE=MySQL 是为了和线上 MySQL 语法尽量保持一致
-- ============================================================

-- 会话：一个会话 = 一段连续的对话
CREATE TABLE IF NOT EXISTS chat_session (
    id          BIGINT PRIMARY KEY,
    title       VARCHAR(200),
    created_at  TIMESTAMP,
    updated_at  TIMESTAMP
);

-- 消息：用户说的话、模型说的话、工具返回的东西，都存这里
CREATE TABLE IF NOT EXISTS chat_message (
    id              BIGINT PRIMARY KEY,
    session_id      BIGINT NOT NULL,
    role            VARCHAR(20) NOT NULL,   -- system / user / assistant / tool
    content         VARCHAR(20000),
    tool_calls_json VARCHAR(20000),         -- assistant 发起工具调用时，把这批调用序列化存下来
    tool_call_id    VARCHAR(80),            -- role=tool 时，对应哪一个工具调用
    created_at      TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_msg_session ON chat_message (session_id, id);

-- 工具调用流水：可观测性的基础，也是你后面写"成功率"的数据来源
CREATE TABLE IF NOT EXISTS tool_call_log (
    id          BIGINT PRIMARY KEY,
    task_id     VARCHAR(64),
    session_id  BIGINT,
    tool_name   VARCHAR(80),
    arguments   VARCHAR(4000),
    output      VARCHAR(20000),
    success     BOOLEAN,
    cost_ms     INT,
    created_at  TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_log_task ON tool_call_log (task_id);

-- 下面是"业务数据"，也就是工具真正要查的东西（演示用的假数据）
CREATE TABLE IF NOT EXISTS server_info (
    host        VARCHAR(64) PRIMARY KEY,
    name        VARCHAR(100),
    cpu         INT,          -- CPU 使用率 %
    mem         INT,          -- 内存使用率 %
    disk        INT,          -- 磁盘使用率 %
    status      VARCHAR(20),  -- HEALTHY / DEGRADED / DOWN
    services    VARCHAR(500),
    updated_at  TIMESTAMP
);

CREATE TABLE IF NOT EXISTS slow_log (
    id          BIGINT PRIMARY KEY,
    host        VARCHAR(64),
    sql_text    VARCHAR(4000),
    cost_ms     INT,
    created_at  TIMESTAMP
);

CREATE TABLE IF NOT EXISTS runbook (
    id          BIGINT PRIMARY KEY,
    keyword     VARCHAR(100),
    title       VARCHAR(200),
    content     VARCHAR(8000)
);
