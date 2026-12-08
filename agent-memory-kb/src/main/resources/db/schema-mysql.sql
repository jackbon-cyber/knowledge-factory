-- 知识工厂治理数据存储 —— MySQL 8 方言
--
-- 见 design.md D6：建表脚本按方言分发，本文件由 KB_DB_DIALECT=mysql 选中。
--
-- 与 H2 版的差异：
--   1. CLOB    → LONGTEXT   （MySQL 的 TEXT 族有 64KB 上限，溯源 JSON 可能超限）
--   2. BOOLEAN → TINYINT(1) （MySQL 没有真正的布尔类型）
--   3. TIMESTAMP → DATETIME(6)（MySQL 的 TIMESTAMP 上限到 2038 年且带时区转换，
--                             DATETIME 存字面值，微秒精度）
--   4. 索引内联进 CREATE TABLE —— MySQL 8 不支持 CREATE INDEX IF NOT EXISTS，
--      而 Spring 的脚本分割器不识别 DELIMITER，存储过程方案不可用。
--      内联索引配合 CREATE TABLE IF NOT EXISTS 天然幂等：
--      表存在则整张表（含索引）都不动，表不存在则连同索引一次建好。
--
-- 其余 DDL 与 H2 版逐字一致 —— 表名、列名、索引名、索引列序完全相同，
-- 保证三方言下的治理表结构语义一致（见 spec「三种方言的表结构与索引语义一致」）。

-- 缺口标记：业务智能体上报的「哪里不对」
CREATE TABLE IF NOT EXISTS kb_flag (
    `id`          VARCHAR(36)  NOT NULL,
    `agent_id`    VARCHAR(128) NOT NULL,
    `domain_id`   VARCHAR(64)  NOT NULL DEFAULT 'default',
    `trace_id`    VARCHAR(36),
    `issue_type`  VARCHAR(16)  NOT NULL,
    `description` LONGTEXT     NOT NULL,
    `suggestion`  LONGTEXT,
    `status`      VARCHAR(16)  NOT NULL,
    `created_at`  DATETIME(6)  NOT NULL,
    PRIMARY KEY (`id`),
    -- 按状态查待处理标记，按上报时间升序 —— 最早的缺口优先处理
    KEY idx_kb_flag_status (`status`, `created_at`),
    -- 按域查待处理标记 —— 域隔离的读侧入口
    KEY idx_kb_flag_domain (`domain_id`, `status`, `created_at`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- 运行轨迹：业务智能体一次运行的完整执行过程，含工具调用链
CREATE TABLE IF NOT EXISTS kb_agent_trace (
    `id`         VARCHAR(36)  NOT NULL,
    `agent_id`   VARCHAR(128) NOT NULL,
    `session_id` VARCHAR(128) NOT NULL,
    `input`      LONGTEXT     NOT NULL,
    `steps`      LONGTEXT,
    `output`     LONGTEXT,
    `created_at` DATETIME(6)  NOT NULL,
    PRIMARY KEY (`id`),
    KEY idx_kb_trace_agent (`agent_id`, `created_at`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- 知识条目：知识条目的治理元数据（不含正文与向量）
CREATE TABLE IF NOT EXISTS kb_knowledge_item (
    `id`             VARCHAR(36)  NOT NULL,
    `document_id`    VARCHAR(128) NOT NULL,
    `domain_id`      VARCHAR(64)  NOT NULL DEFAULT 'default',
    `type`           VARCHAR(16)  NOT NULL,
    `title`          VARCHAR(256) NOT NULL,
    `version`        INT          NOT NULL,
    `effective_from` DATETIME(6)  NOT NULL,
    `status`         VARCHAR(16)  NOT NULL,
    `source_refs`    LONGTEXT,
    `updated_at`     DATETIME(6)  NOT NULL,
    PRIMARY KEY (`id`),
    KEY idx_kb_item_status (`status`, `effective_from`),
    KEY idx_kb_item_document (`document_id`),
    -- 按域查条目 —— 域隔离的读侧入口
    KEY idx_kb_item_domain (`domain_id`, `status`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- 策展运行记录：知识工厂的运行日志
CREATE TABLE IF NOT EXISTS kb_curator_run (
    `id`                  VARCHAR(36) NOT NULL,
    `started_at`          DATETIME(6) NOT NULL,
    `finished_at`         DATETIME(6),
    `flags_processed`     LONGTEXT,
    `knowledge_updated`   LONGTEXT,
    -- 本次运行覆盖的业务域（JSON 数组）：一次调度批处理跨域标记
    `domain_ids`          LONGTEXT,
    `status`              VARCHAR(16),
    -- 审核闸门状态：闸门关闭时写入的知识未经人工审核，事后必须可追溯
    `approval_gate_enabled` TINYINT(1),
    PRIMARY KEY (`id`),
    KEY idx_kb_run_started (`started_at`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- 修复方案：策展产出的待审核工作项
CREATE TABLE IF NOT EXISTS kb_curation_plan (
    `id`             VARCHAR(36)  NOT NULL,
    `flag_id`        VARCHAR(36)  NOT NULL,
    `domain_id`      VARCHAR(64)  NOT NULL DEFAULT 'default',
    `title`          VARCHAR(256) NOT NULL,
    `content`        LONGTEXT     NOT NULL,
    `source_id`      VARCHAR(128),
    `trace_id`       VARCHAR(36),
    `status`         VARCHAR(16)  NOT NULL,
    `submitted_at`   DATETIME(6)  NOT NULL,
    `written_at`     DATETIME(6),
    `failure_reason` VARCHAR(512),
    -- 跨条目归纳时参与归纳的全部标记标识（JSON 数组）—— 单条处理时为空
    `related_flag_ids` LONGTEXT,
    PRIMARY KEY (`id`),
    -- 待审核队列按提交时间升序 —— 最早的方案先审
    KEY idx_kb_plan_status (`status`, `submitted_at`),
    -- 同一标记同时最多一个待审核方案，防止审核队列被重复方案淹没
    KEY idx_kb_plan_flag (`flag_id`, `status`),
    -- 审核队列按域隔离查看
    KEY idx_kb_plan_domain (`domain_id`, `status`, `submitted_at`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- 审核记录：审核动作的只追加事件流，不覆盖不删除
CREATE TABLE IF NOT EXISTS kb_curation_approval (
    `id`         VARCHAR(36)  NOT NULL,
    `plan_id`    VARCHAR(36)  NOT NULL,
    `decision`   VARCHAR(16)  NOT NULL,
    `reviewer`   VARCHAR(128) NOT NULL,
    `decided_at` DATETIME(6)  NOT NULL,
    `reason`     VARCHAR(512),
    PRIMARY KEY (`id`),
    KEY idx_kb_approval_plan (`plan_id`, `decided_at`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- 策展互斥锁：全局单锁，锁行带过期时间以应对进程崩溃
CREATE TABLE IF NOT EXISTS kb_curator_lock (
    `id`          VARCHAR(36)  NOT NULL,
    `holder`      VARCHAR(128) NOT NULL,
    `acquired_at` DATETIME(6)  NOT NULL,
    `expires_at`  DATETIME(6)  NOT NULL,
    PRIMARY KEY (`id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
