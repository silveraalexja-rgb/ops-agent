-- ============================================================
-- MySQL 建表 + 演示数据（mysql profile 自动执行）
-- 用 INSERT IGNORE 保证重复启动不会主键冲突
-- ============================================================

CREATE TABLE IF NOT EXISTS chat_session (
    id          BIGINT PRIMARY KEY,
    title       VARCHAR(200),
    created_at  DATETIME,
    updated_at  DATETIME
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS chat_message (
    id              BIGINT PRIMARY KEY,
    session_id      BIGINT NOT NULL,
    role            VARCHAR(20) NOT NULL,
    content         TEXT,
    tool_calls_json TEXT,
    tool_call_id    VARCHAR(80),
    created_at      DATETIME,
    KEY idx_msg_session (session_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS tool_call_log (
    id          BIGINT PRIMARY KEY,
    task_id     VARCHAR(64),
    session_id  BIGINT,
    tool_name   VARCHAR(80),
    arguments   VARCHAR(4000),
    output      TEXT,
    success     TINYINT(1),
    cost_ms     INT,
    created_at  DATETIME,
    KEY idx_log_task (task_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS server_info (
    host        VARCHAR(64) PRIMARY KEY,
    name        VARCHAR(100),
    cpu         INT,
    mem         INT,
    disk        INT,
    status      VARCHAR(20),
    services    VARCHAR(500),
    updated_at  DATETIME
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS slow_log (
    id          BIGINT PRIMARY KEY,
    host        VARCHAR(64),
    sql_text    VARCHAR(4000),
    cost_ms     INT,
    created_at  DATETIME
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS runbook (
    id          BIGINT PRIMARY KEY,
    keyword     VARCHAR(100),
    title       VARCHAR(200),
    content     TEXT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT IGNORE INTO server_info (host, name, cpu, mem, disk, status, services, updated_at) VALUES
('checkout-01', '订单结算服务 #1', 92, 78, 61, 'DEGRADED', 'checkout-api,payment-client,mq-consumer', NOW()),
('order-02',    '订单查询服务 #2', 41, 55, 48, 'HEALTHY',  'order-api,es-sync',                     NOW()),
('gateway-01',  'API 网关 #1',     23, 38, 71, 'HEALTHY',  'nginx,gateway-core',                    NOW());

INSERT IGNORE INTO slow_log (id, host, sql_text, cost_ms, created_at) VALUES
(1, 'checkout-01', 'SELECT id,user_id,amount,status FROM t_order WHERE user_id = ? AND status = ? ORDER BY create_time DESC LIMIT 20', 4820, NOW() - INTERVAL 4 MINUTE),
(2, 'checkout-01', 'UPDATE t_order SET status = ?, update_time = ? WHERE id = ?', 2310, NOW() - INTERVAL 11 MINUTE),
(3, 'checkout-01', 'SELECT count(*) FROM t_order WHERE create_time > ? AND status = ''PAID''', 1870, NOW() - INTERVAL 17 MINUTE),
(4, 'order-02',    'SELECT * FROM t_order WHERE order_no = ?', 320, NOW() - INTERVAL 6 MINUTE);

INSERT IGNORE INTO runbook (id, keyword, title, content) VALUES
(1, 'CPU', 'CPU 使用率飙高处置手册',
 '1. 先确认是否流量突增：对比 QPS 曲线，若同步上涨属于容量问题，优先扩容或限流。\n2. 排除慢 SQL：查看数据库慢查询，重点关注未走索引的大表扫描。\n3. 检查连接池：连接池耗尽会导致线程堆积，表现为 CPU 与 RT 同时上涨。\n4. 检查 GC：频繁 Full GC 也会拉高 CPU，用 jstat 观察。\n5. 严禁直接重启：重启会掩盖问题，且流量会打到其它实例。'),
(2, 'OOM', '内存溢出（OOM）处置手册',
 '1. 保留现场：dump 堆内存 jmap -dump:format=b,file=heap.hprof <pid>。\n2. 看 GC 日志确认是泄漏还是容量不足。\n3. 常见原因：本地缓存无上限、大对象一次性加载、连接未关闭。\n4. 止血手段：重启 + 限流，随后按 dump 分析结果修复。'),
(3, '连接池', '数据库连接池耗尽处置手册',
 '1. 现象：获取连接超时，接口大量 500，CPU 可能不高。\n2. 检查是否有慢 SQL 长时间占用连接。\n3. 检查代码中是否存在连接未释放（try-with-resources 缺失）。\n4. 临时手段：适当调大 maximumPoolSize，但必须同步排查根因。');
