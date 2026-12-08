# knowledge-factory · 知识工厂

> 一个会从真实使用中长出正确内容的知识库。

## 这是什么

不是「更多文档」，不是「更好的检索」。

当业务智能体遇到知识盲区时，这个盲区能被**记录**、被**修复**，
而且修复之后**同一个错误不再犯**。

一句话验收断言：

```
第一轮：知识库没有某口径 → 业务轨上报缺口 → 输出含「需核实」提示
          ↓
        手动策展 → 依据权威信源写入正确口径
          ↓
第二轮：同一请求 → 命中新写入的口径 → 不再需要核实
```

## 与 agent-memory-kb 的关系

本仓库是**知识工厂增强层**，知识底座复用 [`agent-memory-kb`](agent-memory-kb/)：

| 层次 | 位置 | 状态 |
|---|---|---|
| 知识底座（存储、检索、切片、嵌入、四层记忆） | `agent-memory-kb/` | **已有，零改动** |
| 知识工厂增强层（治理元数据、双轨装配、策展） | `agent-memory-kb/src/main/java/.../factory/` | 本仓库新增 |

底座的既有能力（摄取、向量存储、语义检索、引用溯源、质量门禁、四层记忆）
**一行未改**。增强层是纯增量的：新增治理表、新增一个上报工具、
新增一套策展能力，现有知识库行为完全不变。

> 底座代码以子目录形式随本仓库一起管理，方便单仓构建与版本对齐。
> **抽仓决策**：暂不抽。阶段三要改的正是增强层里的版本/生效时间语义，
> 此时拆仓会让每次改动都跨仓库摩擦，而「多业务智能体独立接入」的收益要到阶段四才兑现。
> 拆分方案与决策理由见 `docs/adr/001-knowledge-factory-boundary.md`。

## 核心纪律

> **干活的不改库，改库的不干活。**

不靠提示词约束，不靠运行时角色检查，靠**工具装配隔离** ——
业务智能体的工具集合里根本不装写库工具。

## 架构

```
业务轨（不阻断交付）              策展轨（唯一写入点）
  检索知识库                          调度（互斥 + 空运行跳过）
    ↓ 未命中                                ↓
  ReportKnowledgeGapTool              CuratorService
    ↓ 上报缺口                              ↓
  kb_flag（待处理标记）                主题 → 权威信源精确匹配
                                           ↓
                                    ┌──────┴──────┐
                                    │ 审核闸门      │
                                    │（默认开启）  │
                                    └──────┬──────┘
                              批准 ↓              ↓ 驳回
                          KnowledgeWriter    保留方案，可再提交
                              ↓
                    kb_knowledge_item → 向量库
                              ↓
                    草稿 DRAFT → 生效 ACTIVE → 归档 ARCHIVED
                                ↑            ↑
                    批准即生效      被新版本替代
```

**治理元数据落关系库，不进向量库 metadata** —— 版本的生效时间需要时间过滤与事务。

**业务轨检索按治理状态过滤** —— 只有「已生效且当前在效」的条目才进入回答。
草稿（没人签字）与归档（已被替代）都被剔除。这就是「回答正确不代表引用正确」
的落地方式：答案引的那条知识，必须是当时真正生效的那一版。

**信源不可读时宁可不改** —— 「先改了再说」正是错误自我强化的起点。

### 知识条目的三态

```
DRAFT（草稿）──批准──> ACTIVE（生效）──被新版本替代──> ARCHIVED（归档）
   │                                                              │
   └──── 业务轨不可见                                          仍可按版本查回
                        ACTIVE 才是业务轨唯一看得见的状态
```

- 文档标识由**主题哈希派生**（`KnowledgeDocumentId`）—— 同一主题构成同一条文档的多个版本。
  若标识随机生成，「生效条目被替代后转归档」永远不可能成立。
- 新版本是**独立的记录**（条目标识不同、文档标识相同）—— 否则按文档查历史版本
  只能查到一行，历史当场消失。
- 归档 ≠ 删除 —— 归档条目仍可按版本与生效时间查回。

## 构建与测试

```bash
# 后端：单元 + 端到端
cd agent-memory-kb
mvn -B clean verify

# 前端控制台
cd frontend
npm ci
npm run typecheck && npm run test
```

### 两级测试的分工

| 阶段 | 插件 | 范围 | 失败语义 |
|---|---|---|---|
| `test` | surefire | `*Test` | 单元测试失败 = 代码坏了 |
| `verify` | failsafe | `*IT` | 端到端失败 = 集成契约被破坏 |

> **为什么必须分开**：混在一个阶段会让「单元全绿但端到端已崩」看不出来。

### 需要外部服务的端到端用例

带显式环境变量开关，**没有开关时明确跳过，而不是误报失败** ——
报错指向「网络不可达 / 鉴权失败」这类与本工程代码无关的原因，
会把真实缺陷淹没在噪音里。

| 开关 | 覆盖的用例 | 需要的服务 |
|---|---|---|
| `E2E_IT=true` | `EndToEndIT` / `EndToEndRealIT` / `LatencyBreakdownIT` | ChromaDB + 嵌入服务 |
| `CHROMA_IT=true` | `ChromaClientIT` / `SimpleKnowledgeWiringIT` / `QualityEvaluationIT` | ChromaDB |
| `DASHSCOPE_API_KEY` | `AgentChatIT` / `EndToEndRealIT` | 真实对话模型 |

**核心验收断言不依赖任何外部服务** —— `CurationGateLoopIT`、
`KnowledgeFactoryLoopIT` 与 `VersionGovernanceLoopIT` 只用 H2，在 CI 上永远真实执行：

```
定时触发 → 产出待审核方案 → 知识库未被修改（闸门拦住）
          ↓
人工审核批准 → 写入知识库 + 标记置为已解决
          ↓
驳回路径：知识库未被修改 + 方案内容保留可再提交
```

治理闭环补全后，版本治理的闭环断言同样只用 H2：

```
策展 → 产出待审核方案 → 知识库未被修改
        ↓
批准 → 条目从草稿转为生效 → 业务轨可见
        ↓
同主题再次策展 → 产生 v2 → v1 转归档 → v1 不再被业务轨检索到
```

## 配置

全部敏感配置走环境变量，无明文密钥：

| 环境变量 | 默认值 | 说明 |
|---|---|---|
| `KB_DB_DIALECT` | `h2` | 治理表建表脚本方言：`h2` / `postgresql` / `mysql` |
| `KB_DATASOURCE_URL` | H2 内存库 | 治理数据源 |
| `DASHSCOPE_API_KEY` | 空 | 嵌入服务 / 对话模型凭据 |
| `CHROMA_BASE_URL` | `http://localhost:8765` | 向量库地址 |
| `CURATION_SCHEDULER_ENABLED` | `false` | 策展调度开关 —— 默认关闭，上线时不要突然开始自动写库 |
| `CURATION_APPROVAL_GATE_ENABLED` | `true` | 审核闸门 —— 默认开启，写入前必须有人签字 |
| `KB_ALLOW_SINGLE_SOURCE_FALLBACK` | `false` | 单信源退化路径 —— 迁移期保险丝，默认关闭 |
| `KB_CROSS_ITEM_SYNTHESIS` | `false` | 跨条目归纳 —— 默认关闭，先在测试环境开启观察 |
| `KB_GOVERNED_RETRIEVAL_ENABLED` | `false` | 业务轨治理过滤 —— 默认关闭，**开启前必须先做存量数据迁移** |

> **关于单信源退化路径**：阶段三 D4 移除了「恰好只有一个权威信源就用它」的分支。
> 留着它，主题匹配就永远得不到真正验证 ——
> 因为它会让「配错了主题映射」看起来「好像能跑」。
> 默认关闭 = 立刻暴露配置缺失；保留开关 = 迁移期不炸。

## 治理运维

治理能力（巡检、溯源反查、老化清理、存量迁移）通过 HTTP 端点暴露，
**不装配给任何智能体** —— 运维动作是人的职责，不该由模型触发。

| 端点 | 方法 | 用途 |
|---|---|---|
| `/api/governance/items/effective` | GET | 查某时刻在效（已生效且当前在效）的条目 |
| `/api/governance/items/versions` | GET | 按 `documentId` 查回全部历史版本（含归档） |
| `/api/governance/items/{id}/provenance` | GET | 反查条目的信源出处 |
| `/api/governance/consistency` | GET | 治理存储与向量存储的一致性巡检 |
| `/api/governance/flags/aging` | POST | 清理老化标记（置为「已失效」，不删记录） |
| `/api/governance/migration/legacy-items` | GET | **预览**存量条目迁移（只读，不改数据） |
| `/api/governance/migration/legacy-items` | POST | 执行存量条目迁移 |

### 上线顺序：迁移必须在开过滤开关之前

`KB_GOVERNED_RETRIEVAL_ENABLED=true` 打开后，业务轨检索只返回
「已生效且当前在效」的条目。而治理闭环补全之前，**存量条目全部停在 `DRAFT`** ——
过滤一开，业务轨检索会**全部落空**。那不是「更安全」，是「不可用」。

正确顺序：

```
1. 部署新版本（治理闭环补全）
2. GET  /api/governance/migration/legacy-items          ← 先预览，看清会改哪些行
3. POST /api/governance/migration/legacy-items          ← 执行迁移
4. 核对返回的 activeCount 与生效文档数一致
5. 设置 KB_GOVERNED_RETRIEVAL_ENABLED=true              ← 最后才开过滤
```

**迁移判据（保守，宁可漏迁不可错迁）**：

| 判据 | 含义 | 为什么需要 |
|---|---|---|
| 1. 条目状态为 `DRAFT` | 只处理草稿 | 已是生效的条目不需要迁 |
| 2. 该文档有 `WRITTEN` 状态的方案 | 「人批准过且写入成功」 | 只看 1 会把没人审过的草稿也迁成生效 —— 等于绕过审核闸门 |
| 3. 该文档下无其他 `ACTIVE` 版本 | 一个文档只能有一个生效版本 | 违反会让「当时在效的是什么」这个问题的答案不唯一 |

迁移**幂等** —— 重复执行不会重复迁移。

#### 审核闸门关闭过的部署

那类部署从未产生过审核方案，条目是策展直接写入的，
「写完即生效」正是闸门关闭时的既定语义。它们同样停在 `DRAFT`，
但用默认的 `REVIEWED_ONLY` 模式**迁不出来**。这时显式指定激进模式：

```bash
curl -X POST "http://localhost:8080/api/governance/migration/legacy-items?mode=INCLUDE_UNREVIEWED"
```

> **这个模式只在闸门关闭过的部署上用。**
> 在闸门开启的部署上用它，等于绕过审核把全部草稿放行。

### 一致性巡检读什么

```
GET /api/governance/consistency
```

| 字段 | 含义 |
|---|---|
| `vectorStoreAvailable` | 向量库是否可用 —— **false 表示本次未得出脱节结论** |
| `confirmedConsistent` | 是否已确认无脱节 —— 向量库不可用时**恒为 false** |
| `missingInVectorStore` | 关系库有、向量库无的文档标识（真脱节） |
| `missingInRelationalStore` | 向量库有、关系库无的文档标识（孤儿文档） |

> **「无法检查」与「已确认无脱节」必须显式区分** ——
> 把「向量库连不上」报成「没有脱节」，会让运维误以为系统健康，
> 而实际有一整类问题被完全掩盖。这是巡检工具最危险的缺陷。
>
> 巡检**只读不写**：巡检若同时修改数据，「还剩多少问题」就永远答不上。
> 巡检报告与修复动作必须分开。

### 溯源反查的三种结果

`GET /api/governance/items/{id}/provenance` 的结果能区分三种情况：

| 情况 | `itemFound` | `hasProvenance` |
|---|---|---|
| 条目不存在 | `false` | `false` |
| 条目存在但无溯源 | `true` | `false` |
| 条目存在且有溯源 | `true` | `true` |

> 「查不到」与「查到了但没出处」是两件事 —— 混同会让「知识来源不可查」
> 这个质量问题被当成「知识不存在」而漏掉。

## 文档

| 文档 | 内容 |
|---|---|
| [`docs/架构说明.md`](docs/架构说明.md) | 分层设计与各阶段演进 |
| [`docs/踩坑清单.md`](docs/踩坑清单.md) | 实现过程中踩过的坑与决策理由 |
| [`docs/adr/001-knowledge-factory-boundary.md`](docs/adr/001-knowledge-factory-boundary.md) | 仓库边界与抽仓决策 |
| [`docs/GLOSSARY.md`](docs/GLOSSARY.md) | 术语表 |
| [`openspec/`](openspec/) | 规格契约库（变更 → 实施 → 归档的完整轨迹） |

## 许可

见仓库根目录。
