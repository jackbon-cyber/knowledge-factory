-- 知识工厂阶段一：治理数据存储（见 design.md D2）
--
-- 四张表存治理元数据，知识正文与向量仍在向量库，两者通过 document_id 关联。
-- 刻意不把版本 / 生效时间 / 状态塞进向量库 metadata ——
-- 向量库的元数据列若未在初始化时显式定义，后续带元数据条件的查询会报错，
-- 且排查极费时间。

-- 缺口标记：业务智能体上报的「哪里不对」
CREATE TABLE IF NOT EXISTS kb_flag (
    id          VARCHAR(36)  PRIMARY KEY,
    agent_id    VARCHAR(128) NOT NULL,
    trace_id    VARCHAR(36),
    issue_type  VARCHAR(16)  NOT NULL,
    description TEXT         NOT NULL,
    suggestion  TEXT,
    status      VARCHAR(16)  NOT NULL,
    created_at  TIMESTAMP    NOT NULL
);
-- 按状态查待处理标记，按上报时间升序 —— 最早的缺口优先处理
CREATE INDEX IF NOT EXISTS idx_kb_flag_status ON kb_flag (status, created_at);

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

-- 策展运行记录：知识工厂的运行日志
CREATE TABLE IF NOT EXISTS kb_curator_run (
    id                VARCHAR(36) PRIMARY KEY,
    started_at        TIMESTAMP   NOT NULL,
    finished_at       TIMESTAMP,
    flags_processed   CLOB,
    knowledge_updated CLOB,
    status            VARCHAR(16)
);
CREATE INDEX IF NOT EXISTS idx_kb_run_started ON kb_curator_run (started_at);
