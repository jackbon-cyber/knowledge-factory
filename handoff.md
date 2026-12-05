# 交接文档 · 知识工厂阶段二

**日期**：2026-12-05
**变更**：`add-knowledge-curator-scheduler`
**仓库**：`D:\myproject\knowledge-factory`

---

## 一、已确认的结论

| 结论 | 依据 |
|---|---|
| **写权限靠工具装配隔离，不靠运行时检查** | 运行时 `if (isCurator())` 依赖每个调用点记得判断，漏一个就破纪律。装配期隔离是结构性的：不装配 = 不存在这个能力 |
| **治理元数据落关系库，不进向量库 metadata** | 向量库的 metadata 列需在集合初始化时显式定义，后续带条件的查询会报错且排查极费时间。且版本/生效时间需要时间过滤与事务 |
| **原始信源不可读时宁可不改** | 「先改了再说」正是错误自我强化的起点。错的写进去 → 被检索 → 用来生成报告 → 没人发现是错的 → 继续被引用 |
| **审核闸门是写入的必经之路** | 错误的传播是**全量**的，抽样审核拦不住；错误的知识不会自己暴露，所以「写入后回滚」也不可行。闸门关闭不是「不写」而是「写但不审」，且必须留痕 |
| **互斥用关系库行锁，不用内存锁** | 调度必然多实例部署，内存锁在实例间**互不可见** —— 用它做互斥等于没有互斥 |
| **朴素调度 + 互斥，不引入分布式调度组件** | 互斥到位后，「谁负责触发」与「同时只能有一个干活」是两件事。前者少一个组件、少一类故障模式，且两者解耦便于将来替换 |
| **审核记录独立成表，不复用策展运行记录** | 方案是**工作项**（有状态会流转），审核记录是**事件**（只追加）—— 生命周期不同，复用会破坏 upsert 语义 |
| **驳回不丢方案** | 驳回的是**这次方案**，不是**这个问题**。丢弃会让同一问题被反复重新推导，两次答案还可能不同，反而让审核者无从比较 |

---

## 二、做到哪一步

### 阶段一：已交付 ✅

**27/27 任务完成**，openspec strict 校验通过。

| 层次 | 产出 |
|---|---|
| 规格 | `proposal.md` + 4 份 spec delta（23 requirement / 38 scenario）+ `design.md` + `tasks.md` |
| 存储层 | `kb_flag` / `kb_agent_trace` / `kb_knowledge_item` / `kb_curator_run` 四表 + JdbcTemplate 仓储 |
| 信源层 | `ProvenanceService`（权威判定 + 冲突显式记录与裁决留痕） |
| 轨迹层 | `AgentTraceCollector`（带序号保证并发下的调用顺序）+ `RuntimeContext.extras` 跨线程投递 |
| 业务轨 | `ReportKnowledgeGapTool`（上报不阻断交付） |
| 策展轨 | `CuratorService`（知识库唯一写入点）+ `CuratorAgentFactory` |
| 装配 | `AgentFactory` 增量装配上报工具；`KnowledgeFactoryConfiguration` 集中装配治理层 |
| 测试 | **333 个用例全绿**（基线 271 保持绿，新增 62） |
| 文档 | `docs/架构说明.md`、`docs/踩坑清单.md`、`README.md`、ADR-001 |

### 阶段一规格已同步到主规格 ✅

`openspec/specs/` 下 4 个主规格已建立（阶段二需要 MODIFIED 它们，必须先同步）：

| 主规格 | requirement 数 |
|---|---|
| `knowledge-gap-flagging` | 4 |
| `knowledge-source-provenance` | 3 |
| `agent-run-tracing` | 3 |
| `knowledge-curation` | 6 |

### 阶段二：已交付 ✅

**32/32 任务完成**，openspec strict 校验通过。

| 层次 | 产出 |
|---|---|
| 规格 | `proposal.md` + 3 份 spec delta（2 新增能力 + 1 修改）+ `design.md`（D1–D7）+ `tasks.md` |
| 存储层 | `kb_curation_plan` / `kb_curation_approval` / `kb_curator_lock` 三表 + 三个仓储 |
| 审核层 | `ApprovalService`（提交/批准/驳回/再提交/队列查询）+ `CurationProposal` / `CurationApproval` 领域对象 |
| 调度层 | `CuratorScheduler`（互斥 + 空运行跳过 + 失败不中断）+ `CuratorSchedulingTrigger`（显式线程池） |
| 写入层 | 抽出 `KnowledgeWriter` —— 打破 `CuratorService` ↔ `ApprovalService` 的循环依赖 |
| 端点层 | `/api/curation/approval/{queue,by-flag,approve,reject,resubmit,history}` |
| 配置 | `memorykb.curation.*`（调度默认关闭、闸门默认开启） |
| 测试 | **373 个用例全绿**（基线 333 保持绿，新增 40） |
| 文档 | `docs/架构说明.md`（新增阶段二章节）、`docs/踩坑清单.md`（新增 5 个坑） |

### 核心验收断言已通过

```
定时触发 → 产出待审核方案 → 知识库未被修改（闸门拦住）
          ↓
        人工审核批准 → 写入知识库 + 标记置为已解决
          ↓
       驳回路径：知识库未被修改 + 方案内容保留可再提交   ✅
```

验证入口：`CurationGateLoopIT.scheduledTriggerProducesProposalApprovedBeforeWrite`

---

## 三、未解决的问题

### 阶段二已知缺口（显式记录，未掩饰）

| 缺口 | 影响 | 计划 |
|---|---|---|
| **缺跨条目归纳**（阶段一 D7） | 文章把「跨条目归纳」称为策展轨相对业务轨的**核心增量**，阶段一与阶段二**均不实现** | 阶段三 |
| **两套存储一致性未校验** | 关系库 `document_id` 与向量库 `document_id` 脱节时没有检测 | 阶段三 |
| **主题到信源匹配较粗** | 退化路径是「只有一个权威信源时直接用它」，多个信源时匹配不准 | 阶段三 |
| **审核者是自由字符串** | 不绑定身份系统，谁都能填 | 后续变更接 SSO |
| **审核队列无分页** | 只按状态查，数据量大后查询会变慢 | 数据量真实后再定 |
| **无审核积压告警** | 积压量可查（`pendingCount`）但不告警 | 阶段四指标看板 |
| **多实例下有 N-1 次空触发** | 无副作用，但有日志噪音 | 实例数大时再评估 |

### 待用户确认

1. **生产关系库选型** —— 生产用 MySQL / PostgreSQL / 其他？
   影响 `KB_DATASOURCE_*` 配置与建表脚本方言。
   **阶段二上线前必须定** —— 互斥锁用了条件 UPDATE，两种库都支持，但方言要核对。
2. **是否归档阶段一变更** —— `openspec archive add-knowledge-factory-dual-track --yes`
   （阶段一规格已同步到主规格，归档不会丢内容）
3. **是否归档阶段二变更** —— `openspec archive add-knowledge-curator-scheduler --yes`
4. **底座是否抽为独立仓库** —— 当前 `agent-memory-kb/` 以子目录形式随本仓库管理。

---

## 四、下一步

### 阶段二收尾

```powershell
cd D:\myproject\knowledge-factory

# 确认全量绿
cd agent-memory-kb; mvn -B test; cd ..

# 确认规格一致
openspec validate add-knowledge-curator-scheduler --strict

# 归档（需用户同意后执行）
openspec archive add-knowledge-curator-scheduler --yes
```

### 阶段三（下一个 openspec 变更）

`add-knowledge-version-governance`：

- 版本与生效时间全面启用（字段阶段一已备好）
- 溯源引用与引用时间
- 标记状态流转与清理
- **跨条目归纳** —— 补上阶段一 D7 明确留下的缺口
- 两套存储的 `document_id` 一致性校验
- 主题到信源的精确匹配

### 阶段四

`add-knowledge-factory-scale-out`：

- 多业务智能体接入（多轨并发不冲突）
- 跨域冲突裁决
- 指标看板（含审核积压告警）
- 技能包

---

## 五、相关链接

| 用途 | 路径 |
|---|---|
| 阶段二规格（proposal / specs / design / tasks） | `openspec/changes/add-knowledge-curator-scheduler/` |
| 阶段一规格（已同步主规格） | `openspec/changes/add-knowledge-factory-dual-track/` |
| 主规格 | `openspec/specs/` |
| 架构说明 | `docs/架构说明.md` |
| 踩坑清单 | `docs/踩坑清单.md` |
| 术语口径 | `docs/GLOSSARY.md` |
| 边界决策 ADR | `docs/adr/001-knowledge-factory-boundary.md` |
| 治理层源码 | `agent-memory-kb/src/main/java/com/company/bj/agent/memorykb/factory/` |
| 治理层测试 | `agent-memory-kb/src/test/java/com/company/bj/agent/memorykb/factory/` |
| 写入纪律验证 | `agent-memory-kb/src/test/java/.../factory/WriteDisciplineTest.java` |
| 阶段一闭环 E2E | `agent-memory-kb/src/test/java/.../factory/e2e/KnowledgeFactoryLoopIT.java` |
| 阶段二闸门 E2E | `agent-memory-kb/src/test/java/.../factory/e2e/CurationGateLoopIT.java` |

### 关键类速查

| 类 | 职责 |
|---|---|
| `ReportKnowledgeGapTool` | 业务轨上报缺口 |
| `CuratorService` | 策展编排（闸门开启时只产出方案） |
| `KnowledgeWriter` | **知识库唯一写入点**的实现 |
| `ApprovalService` | 审核闸门（提交/批准/驳回/再提交） |
| `CurationProposal` | 待审核的工作项（有状态会流转） |
| `CurationApproval` | 审核事件（只追加不覆盖） |
| `CuratorScheduler` | 周期触发 + 互斥保护 |
| `CuratorSchedulingTrigger` | 定时任务（显式线程池 + 异常兜底） |
| `JdbcCuratorLockRepository` | 关系库行锁互斥（条件 UPDATE 原子性） |
| `CuratorAgentFactory` | 策展智能体装配（写能力在这） |
| `AgentFactory` | 业务智能体装配（**无**写能力） |
| `ProvenanceService` | 信源权威判定与冲突记录 |
| `GovernanceJson` | Jackson 时间类型支持（无条件注册，不做探测） |
