# 交接文档 · 知识工厂阶段一

**日期**：2026-12-05
**变更**：`add-knowledge-factory-dual-track`
**仓库**：`D:\myproject\knowledge-factory`

---

## 一、已确认的结论

| 结论 | 依据 |
|---|---|
| **写权限靠工具装配隔离，不靠运行时检查** | 运行时 `if (isCurator())` 依赖每个调用点记得判断，漏一个就破纪律。装配期隔离是结构性的：不装配 = 不存在这个能力 |
| **治理元数据落关系库，不进向量库 metadata** | 向量库的 metadata 列需在集合初始化时显式定义，后续带条件的查询会报错且排查极费时间。且版本/生效时间需要时间过滤与事务 |
| **轨迹采集复用 `RuntimeContext.extras`** | 该通道已实测确认可跨线程读取。AgentScope 工具调用在 `boundedElastic` 线程上，`ThreadLocal` 在那里不可见 |
| **原始信源不可读时宁可不改** | 「先改了再说」正是错误自我强化的起点。错的写进去 → 被检索 → 用来生成报告 → 没人发现是错的 → 继续被引用 |
| **阶段一策展走单条处理** | 阶段一验证的是「同一错误第二轮不犯」，单条处理足以验证闭环能转，且失败时容易定位 |
| **阶段化交付，每阶段独立可验证** | 阶段一的验收标准本身就是一句可执行的断言，不需要一次做完四阶段 |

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

### 核心验收断言已通过

```
第一轮：知识库无该口径 → 上报缺口 → 输出含「需核实」提示
          ↓
        手动策展 → 依据权威信源写入正确口径
          ↓
第二轮：同一请求 → 命中新写入的口径 → 不再需要核实   ✅
```

验证入口：`KnowledgeFactoryLoopIT.sameErrorIsNotRepeatedInSecondRound`

### 阶段二至四：未开始

见 `docs/架构说明.md` 的「七阶段」。

---

## 三、未解决的问题

### 阶段一已知缺口（显式记录，未掩饰）

| 缺口 | 影响 | 计划 |
|---|---|---|
| **缺跨条目归纳**（design.md D7） | 文章把「跨条目归纳」称为策展轨相对业务轨的**核心增量**，阶段一**不实现**。多条标记冲突只记录不裁决 | 阶段三 |
| **两套存储一致性未校验** | 关系库 `document_id` 与向量库 `document_id` 脱节时没有检测 | 阶段三 |
| **生产关系库选型待定** | 阶段一用 H2 内存库（`KB_DATASOURCE_URL` 可覆盖） | 阶段二前定 |
| **主题到信源匹配较粗** | 退��路径是「只有一个权威信源时直接用它」，多个信源时匹配不准 | 阶段三 |
| **未做定时调度** | 策展手动触发 | 阶段二 |

### 待用户确认

1. **生产关系库选型** —— 生产用 MySQL / PostgreSQL / 其他？这影响 `KB_DATASOURCE_*` 配置与建表脚本方言。
2. **是否归档本变更** —— 归档前需用户明确同意（`openspec archive add-knowledge-factory-dual-track --yes`）。
3. **底座是否抽为独立仓库** —— 当前 `agent-memory-kb/` 以子目录形式随本仓库管理，方便单仓构建；若要独立演进需改为依赖引入。

---

## 四、下一步

### 立即可做（阶段一收尾）

```powershell
cd D:\myproject\knowledge-factory

# 确认全量绿
cd agent-memory-kb; mvn -B test; cd ..

# 确认规格一致
openspec validate add-knowledge-factory-dual-track --strict

# 归档（需用户同意后执行）
openspec archive add-knowledge-factory-dual-track --yes
```

### 阶段二（下一个 openspec 变更）

`add-knowledge-curator-scheduler`：

- 策展工具链完整化（当前 `CuratorAgentFactory` 的工具已就位，阶段二补调度触发）
- 定时调度
- 人工审核闸门
- 生产关系库选型落地

---

## 五、相关链接

| 用途 | 路径 |
|---|---|
| 规格（proposal / specs / design / tasks） | `openspec/changes/add-knowledge-factory-dual-track/` |
| 架构说明 | `docs/架构说明.md` |
| 踩坑清单 | `docs/踩坑清单.md` |
| 术语口径 | `docs/GLOSSARY.md` |
| 边界决策 ADR | `docs/adr/001-knowledge-factory-boundary.md` |
| 实施计划 | `docs/superpowers/plans/2026-12-04-knowledge-factory-dual-track.md` |
| 治理层源码 | `agent-memory-kb/src/main/java/com/company/bj/agent/memorykb/factory/` |
| 治理层测试 | `agent-memory-kb/src/test/java/com/company/bj/agent/memorykb/factory/` |
| 写入纪律验证 | `agent-memory-kb/src/test/java/.../factory/WriteDisciplineTest.java` |
| 闭环 E2E | `agent-memory-kb/src/test/java/.../factory/e2e/KnowledgeFactoryLoopIT.java` |

### 关键类速查

| 类 | 职责 |
|---|---|
| `ReportKnowledgeGapTool` | 业务轨上报缺口 |
| `CuratorService` | 知识库唯一写入点 |
| `CuratorAgentFactory` | 策展智能体装配（写能力在这） |
| `AgentFactory` | 业务智能体装配（**无**写能力） |
| `KnowledgeFlagRepository` | 缺口标记仓储 |
| `AgentTraceCollector` | 轨迹采集 |
| `ProvenanceService` | 信源权威判定与冲突记录 |
| `KnowledgeItem` | 治理元数据（版本/生效时间/状态/溯源） |
| `GovernanceJson` | Jackson 时间类型支持（无条件注册，不做探测） |
