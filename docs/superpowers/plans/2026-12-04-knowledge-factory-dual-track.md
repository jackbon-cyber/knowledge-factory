# 实施计划 · 知识工厂阶段一

- **变更**：`add-knowledge-factory-dual-track`
- **规格**：`openspec/changes/add-knowledge-factory-dual-track/specs/`
- **设计**：`openspec/changes/add-knowledge-factory-dual-track/design.md`
- **任务**：`openspec/changes/add-knowledge-factory-dual-track/tasks.md`

> 本文件是**施工单**：文件级步骤、函数签名、具体测试。
> 不重复需求描述 —— 需求在 spec 里，方案在 design 里。

## 依赖图

```
1.1 (迁移脚本)
  └─> 1.2 flags 仓储 ──┐
  └─> 1.3 traces 仓储 ─┤
  └─> 1.4 items 仓储  ─┼─> 2.1/2.2 信源 ─> 5.x 策展 ─> 6.x 端到端
  └─> 1.5 runs 仓储  ─┤
                      └─> 3.x 轨迹采集 ─> 4.x 标记工具 ─┘
```

无依赖的组可并行；**同一组内严格串行**（后一个任务依赖前一个的产出）。

---

## 1. 治理数据存储层

### 1.1 迁移脚本

**文件**：`agent-memory-kb/src/main/resources/db/migration/V1__knowledge_factory.sql`

四张表：

```sql
CREATE TABLE kb_flag (
    id            VARCHAR(36) PRIMARY KEY,
    agent_id      VARCHAR(128)  NOT NULL,
    trace_id      VARCHAR(36),
    issue_type    VARCHAR(16)   NOT NULL,   -- MISSING | WRONG
    description   TEXT          NOT NULL,
    suggestion    TEXT,
    status        VARCHAR(16)   NOT NULL,   -- PENDING | RESOLVED | IGNORED
    created_at    TIMESTAMP     NOT NULL
);
CREATE INDEX idx_kb_flag_status ON kb_flag(status, created_at);

CREATE TABLE kb_agent_trace (
    id           VARCHAR(36) PRIMARY KEY,
    agent_id     VARCHAR(128) NOT NULL,
    session_id   VARCHAR(128) NOT NULL,
    input        TEXT         NOT NULL,
    steps        CLOB,                      -- 工具调用链 JSON
    output       TEXT,
    created_at   TIMESTAMP    NOT NULL
);

CREATE TABLE kb_knowledge_item (
    id             VARCHAR(36) PRIMARY KEY,
    document_id    VARCHAR(128) NOT NULL,   -- 关联向量库 document_id
    type           VARCHAR(16)  NOT NULL,   -- SKILL | DOMAIN | DATA_GUIDE
    title          VARCHAR(256) NOT NULL,
    version        INT          NOT NULL,
    effective_from TIMESTAMP    NOT NULL,
    status         VARCHAR(16)  NOT NULL,   -- DRAFT | ACTIVE | ARCHIVED
    source_refs    CLOB,                    -- 溯源 JSON
    updated_at     TIMESTAMP    NOT NULL
);
CREATE INDEX idx_kb_item_status ON kb_knowledge_item(status, effective_from);

CREATE TABLE kb_curator_run (
    id                 VARCHAR(36) PRIMARY KEY,
    started_at         TIMESTAMP NOT NULL,
    finished_at        TIMESTAMP,
    flags_processed    CLOB,               -- JSON 数组
    knowledge_updated  CLOB,               -- JSON 数组
    status             VARCHAR(16)         -- SUCCESS | PARTIAL | FAILED
);
```

**验证**：`mvn test` 下迁移可在 H2 上执行；字段与 spec 一一对应。

### 1.2 flags 仓储

**文件**：`agent-memory-kb/src/main/java/.../factory/flag/KnowledgeFlagRepository.java`

```java
public interface KnowledgeFlagRepository {
    void save(KnowledgeFlag flag);
    Optional<KnowledgeFlag> findById(String id);
    List<KnowledgeFlag> findByStatus(FlagStatus status);   // 按 created_at 升序
    void updateStatus(String id, FlagStatus status);
}
```

- 实现：`JpaKnowledgeFlagRepository`（Spring Data JPA）
- 实体：`KnowledgeFlag`（JPA 注解）

### 1.3 traces 仓储

**文件**：`.../factory/trace/AgentTraceRepository.java`

```java
public interface AgentTraceRepository {
    void save(AgentTrace trace);
    Optional<AgentTrace> findById(String id);
    List<AgentTrace> findByTraceIds(Collection<String> ids);  // 按标记反查
}
```

### 1.4 items 仓储

**文件**：`.../factory/item/KnowledgeItemRepository.java`

```java
public interface KnowledgeItemRepository {
    void save(KnowledgeItem item);
    Optional<KnowledgeItem> findById(String id);
    Optional<KnowledgeItem> findByDocumentId(String documentId);
    List<KnowledgeItem> findByStatus(ItemStatus status);
    List<KnowledgeItem> findAllVersions(String documentId);   // 归档后仍可查
}
```

### 1.5 runs 仓储

**文件**：`.../factory/curator/CuratorRunRepository.java`

```java
public interface CuratorRunRepository {
    void save(CuratorRun run);
    Optional<CuratorRun> findById(String id);
    List<CuratorRun> findAll();
}
```

---

## 2. 信源权威判定

### 2.1 权威等级

**文件**：`.../factory/provenance/SourceAuthority.java`（枚举）、`ProvenanceService.java`

```java
public enum SourceAuthority { AUTHORITATIVE, NON_AUTHORITATIVE }

public interface ProvenanceService {
    boolean isAuthoritative(String sourceId);
    void register(String sourceId, SourceAuthority authority);
    List<SourceRef> sourceRefsOf(String itemId);
}
```

### 2.2 冲突记录

**文件**：`.../factory/provenance/SourceConflictRecorder.java`

```java
public interface SourceConflictRecorder {
    void record(String topic, List<String> conflictingSourceIds);
    List<SourceConflict> findByTopic(String topic);
}
```

---

## 3. 轨迹采集

### 3.1 采集器

**文件**：`.../factory/trace/AgentTraceCollector.java`

复用 `CitationCollector` 的模式 —— 挂在 `RuntimeContext.extras`。

```java
public class AgentTraceCollector {
    private final List<TraceStep> steps = new CopyOnWriteArrayList<>();
    public void recordStep(String toolName, String params, String result);
    public AgentTrace snapshot(String agentId, String sessionId, String input, String output);
}
```

`TraceStep`：工具名 + 参数 + 结果 + 顺序。

### 3.2 挂载

**文件**：`.../agent/KnowledgeAgent.java`（改）、`.../agent/AgentContextKeys.java`（改）

在 `ask` 的组装期（**仍在调用线程上**，作用域可见）捕获并放入 `RuntimeContext.extras`。

### 3.3 降级路径

参数拿不到时只记工具名与结果摘要，仍记录顺序。

---

## 4. 业务轨：缺口标记上报

### 4.1 工具

**文件**：`.../factory/flag/ReportKnowledgeGapTool.java`

```java
@Tool(name = "report_knowledge_gap",
      description = "当检索知识库未命中，或命中内容与已知事实不符时，调用本工具上报缺口。")
public String reportGap(
    @ToolParam(name = "description", description = "哪里不对：缺什么，或哪条不对") String description,
    @ToolParam(name = "issue_type", description = "缺失 或 错误") String issueType,
    @ToolParam(name = "suggestion", description = "可选：我建议改成什么", required = false) String suggestion,
    RuntimeContext context);
```

校验：描述非空；issueType ∈ {MISSING, WRONG}。

### 4.2 装配

**文件**：`.../agent/AgentFactory.java`（改）

业务智能体装配：检索工具 + **标记上报工具**。**不装配任何写工具**。

### 4.3 上报不阻断

上报成功与失败两条路径都不阻断最终输出。失败时记录日志。

---

## 5. 策展轨：唯一写入点

### 5.1 工具链

**文件**：`.../factory/curator/CuratorToolChain.java`

```java
public interface CuratorToolChain {
    List<KnowledgeFlag> pendingFlags();
    Optional<AgentTrace> traceOf(String traceId);
    Optional<String> authoritativeSourceFor(String topic);
    CurationPlan plan(KnowledgeFlag flag, AgentTrace trace, String source);
}
```

### 5.2 失败策略

原始信源不可读 → 不修改知识库、标记保持待处理、记录缺失事实。

### 5.3 知识写入

**文件**：`.../factory/curator/KnowledgeWriter.java`

顺序：**先关系库（写 id 与治理元数据）→ 后向量库（写正文与向量）**。
向量库写入复用现有 `IngestionService`。

### 5.4 标记回写 + 运行记录

策展结束 → 标记置 `RESOLVED`；写 `CuratorRun`。

### 5.5 单条处理编排

**文件**：`.../factory/curator/CuratorService.java`

一次处理一条标记（D7）。

### 5.6 策展装配

**文件**：`.../agent/CuratorAgentFactory.java`（新）

与业务智能体**分离的实例**，装配策展工具。

---

## 6. 端到端闭环验证

**文件**：`agent-memory-kb/src/test/java/.../factory/e2e/KnowledgeFactoryLoopIT.java`

核心断言（阶段一的验收）：

```
第一轮：知识库无该口径 → 业务轨上报缺口 → 输出含「需核实」提示
        ↓
      手动策展 → 写入权威信源中的正确口径
        ↓
第二轮：同一请求 → 命中新写入的口径 → 不再出现「需核实」提示
```

**「同一个错误第二轮不犯」= 阶段一闭环成立。**

---

## 7. 文档

- `docs/架构说明.md`
- `docs/踩坑清单.md`
- `README.md`（仓库顶层，说明与 agent-memory-kb 的关系）

---

## 8. 验证命令

```powershell
cd agent-memory-kb
mvn -B test                      # 全部单测
mvn -B test -Dtest=KnowledgeFactoryLoopIT   # 端到端闭环
cd ..
openspec validate add-knowledge-factory-dual-track --strict
node .cursor/skills/spec-driven-flow-pro/scripts/verify-e2e.js add-knowledge-factory-dual-track
```
