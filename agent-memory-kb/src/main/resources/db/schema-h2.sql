-- 知识工厂治理数据存储 —— H2 方言
--
-- 见 design.md D6：建表脚本按方言分发，本文件由 KB_DB_DIALECT=h2 选中（默认值）。
-- H2 是默认库与测试库 —— 治理数据量级小、单机部署够用，零额外依赖即可跑通闭环。
--
-- 四张表存治理元数据，知识正文与向量仍在向量库，两者通过 document_id 关联。
-- 刻意不把版本 / 生效时间 / 状态塞进向量库 metadata ——
-- 向量库的元数据列若未在初始化时显式定义，后续带元数据条件的查询会报错，
-- 且排查极费时间。

-- 缺口标记：业务智能体上报的「哪里不对」
CREATE TABLE IF NOT EXISTS kb_flag (
    id          VARCHAR(36)  PRIMARY KEY,
    agent_id    VARCHAR(128) NOT NULL,
    domain_id   VARCHAR(64)  NOT NULL DEFAULT 'default',
    trace_id    VARCHAR(36),
    issue_type  VARCHAR(16)  NOT NULL,
    description TEXT         NOT NULL,
    suggestion  TEXT,
    status      VARCHAR(16)  NOT NULL,
    created_at  TIMESTAMP    NOT NULL
);
-- 按状态查待处理标记，按上报时间升序 —— 最早的缺口优先处理
CREATE INDEX IF NOT EXISTS idx_kb_flag_status ON kb_flag (status, created_at);
-- 按域查待处理标记 —— 域隔离的读侧入口
CREATE INDEX IF NOT EXISTS idx_kb_flag_domain ON kb_flag (domain_id, status, created_at);

-- 运行轨迹：业务智能体一次运行的完整执行过程，含工具调用链
CREATE TABLE IF NOT EXISTS kb_agent_trace (
    id         VARCHAR(36)  PRIMARY KEY,
    agent_id   VARCHAR(128) NOT NULL,
    session_id VARCHAR(128) NOT NULL,
    input      TEXT         NOT NULL,
    steps      CLOB,
    output     TEXT,
    created_at TIMESTAMP    NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_kb_trace_agent ON kb_agent_trace (agent_id, created_at);

-- 知识条目：知识条目的治理元数据（不含正文与向量）
CREATE TABLE IF NOT EXISTS kb_knowledge_item (
    id             VARCHAR(36)  PRIMARY KEY,
    document_id    VARCHAR(128) NOT NULL,
    domain_id      VARCHAR(64)  NOT NULL DEFAULT 'default',
    type           VARCHAR(16)  NOT NULL,
    title          VARCHAR(256) NOT NULL,
    version        INT          NOT NULL,
    effective_from TIMESTAMP    NOT NULL,
    status         VARCHAR(16)  NOT NULL,
    source_refs    CLOB,
    updated_at     TIMESTAMP    NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_kb_item_status ON kb_knowledge_item (status, effective_from);
CREATE INDEX IF NOT EXISTS idx_kb_item_document ON kb_knowledge_item (document_id);
-- 按域查条目 —— 域隔离的读侧入口
CREATE INDEX IF NOT EXISTS idx_kb_item_domain ON kb_knowledge_item (domain_id, status);

-- 策展运行记录：知识工厂的运行日志
CREATE TABLE IF NOT EXISTS kb_curator_run (
    id                VARCHAR(36) PRIMARY KEY,
    started_at        TIMESTAMP   NOT NULL,
    finished_at       TIMESTAMP,
    flags_processed   CLOB,
    knowledge_updated CLOB,
    -- 本次运行覆盖的业务域（JSON 数组）：一次调度批处理跨域标记
    domain_ids        CLOB,
    status            VARCHAR(16),
    -- 审核闸门状态：闸门关闭时写入的知识未经人工审核，事后必须可追溯
    approval_gate_enabled BOOLEAN
);
CREATE INDEX IF NOT EXISTS idx_kb_run_started ON kb_curator_run (started_at);

-- 知识工厂阶段二：策展审核与调度（见 design.md D4、D2）
--
-- 三张新表：修复方案（工作项）、审核记录（只追加事件）、互斥锁（共享仲裁点）。
-- 刻意把方案与审核记录分表 —— 方案有状态会变，审核记录只追加不改。
-- 互斥锁单独成表 —— 调度必然多实例部署，内存锁在实例间互不可见。

-- 修复方案：策展产出的待审核工作项
CREATE TABLE IF NOT EXISTS kb_curation_plan (
    id             VARCHAR(36)  PRIMARY KEY,
    flag_id        VARCHAR(36)  NOT NULL,
    domain_id      VARCHAR(64)  NOT NULL DEFAULT 'default',
    title          VARCHAR(256) NOT NULL,
    content        TEXT         NOT NULL,
    source_id      VARCHAR(128),
    trace_id       VARCHAR(36),
    status         VARCHAR(16)  NOT NULL,
    submitted_at   TIMESTAMP    NOT NULL,
    written_at     TIMESTAMP,
    failure_reason VARCHAR(512),
    -- 跨条目归纳时参与归纳的全部标记标识（JSON 数组）—— 单条处理时为空
    related_flag_ids TEXT
);
-- 待审核队列按提交时间升序 —— 最早的方案先审
CREATE INDEX IF NOT EXISTS idx_kb_plan_status ON kb_curation_plan (status, submitted_at);
-- 同一标记同时最多一个待审核方案，防止审核队列被重复方案淹没
CREATE INDEX IF NOT EXISTS idx_kb_plan_flag ON kb_curation_plan (flag_id, status);
-- 审核队列按域隔离查看
CREATE INDEX IF NOT EXISTS idx_kb_plan_domain ON kb_curation_plan (domain_id, status, submitted_at);

-- 审核记录：审核动作的只追加事件流，不覆盖不删除
CREATE TABLE IF NOT EXISTS kb_curation_approval (
    id          VARCHAR(36)  PRIMARY KEY,
    plan_id     VARCHAR(36)  NOT NULL,
    decision    VARCHAR(16)  NOT NULL,
    reviewer    VARCHAR(128) NOT NULL,
    decided_at  TIMESTAMP    NOT NULL,
    reason      VARCHAR(512)
);
CREATE INDEX IF NOT EXISTS idx_kb_approval_plan ON kb_curation_approval (plan_id, decided_at);

-- 策展互斥锁：全局单锁，锁行带过期时间以应对进程崩溃
CREATE TABLE IF NOT EXISTS kb_curator_lock (
    id          VARCHAR(36)  PRIMARY KEY,
    holder      VARCHAR(128) NOT NULL,
    acquired_at TIMESTAMP    NOT NULL,
    expires_at  TIMESTAMP    NOT NULL
);
