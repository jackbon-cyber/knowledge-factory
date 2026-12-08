# 阶段三治理闭环补全

## Why

`add-knowledge-version-governance` 已归档，规格写完了，但代码只落地了一半 ——
`tasks.md` 把所有任务都打了 `[x]`，而实际有四条规格要求没有对应实现。

**规格说已经完成、实际没有**，比「规格没写」更危险：读规格的人会相信它已经生效，
而线上行为与规格不符。最要命的一条是**条目永远停在 `DRAFT`** —— 没有任何代码把条目
推到 `ACTIVE`。这意味着治理闭环只差最后一步没接上，而那一步是全部后续治理能力的前提。

## What Changes

### 背景

审计发现的缺口：

| 规格要求 | 实现状态 | 证据 |
|---|---|---|
| 按生效时间过滤检索 | ✅ 已实现 | `JdbcKnowledgeItemRepository.findEffectiveAt()` |
| 跨条目归纳产出统一条目 | ⚠️ 组件有，主路径未接 | `CuratorService.curateSynthesized()` 全项目零调用 |
| 归纳冲突只记录不裁决 | ✅ 已实现 | `CurationSynthesisService.detectConflict()` |
| **知识条目状态三态完整流转** | ❌ **未实现** | 无任何代码把条目推到 `ACTIVE` |
| **业务轨按治理状态过滤** | ❌ **未实现** | Chroma metadata 无版本/状态字段，业务轨分不清草稿与旧版本 |
| **溯源反查 / 老化清理 / 一致性巡检的入口** | ⚠️ 组件有，**无入口** | 三个服务全部只在测试里被调用 |

最要命的是第一条：**条目永远停在 `DRAFT`**。
`KnowledgeWriter.writeWithRelatedFlags()` 与 `CuratorService.writeKnowledgeItem()`
一律走 `KnowledgeItem.draft(...)`，而 `save()` 是纯 INSERT —— 想改已存在的行都做不到。

## 根因

不是漏写几行代码，是**架构上缺了三样东西**：

1. **状态机** —— 条目状态三态流转本质是「改已存在的行」，需要 `update()` 能力；
2. **版本链** —— 文档标识随机生成，同一主题的两次策展落到两条无关文档，
   `findEffectiveAt` 的窗口函数按 `document_id` 分组等于没做治理；
3. **治理与检索的连接** —— 治理字段刻意不进向量库（ADR D2），
   那就得由关系库侧回答「这条命中是不是草稿、是不是已被替代」。

## 决策

见 `docs/adr/001-knowledge-factory-boundary.md` 的 D11。要点：

| 决策点 | 选定 |
|---|---|
| 草稿转生效的触发点 | 审核批准时生效（不新增确认动作） |
| 条目更新的数据模型 | 新增 `update()` 方法，不动 `save()` |
| 文档标识的来源 | 主题哈希派生（`KnowledgeDocumentId`） |
| 新版本的记录方式 | 生成新条目标识，documentId 不变 |
| 业务轨感知治理状态 | 检索后按治理元数据过滤 |
| 归纳与单条的优先级 | 单条优先，归纳排除已处理标记 |
| 巡检/溯源/老化的入口 | 新建只读运维 Controller |
| 治理过滤的默认开关 | 默认关（存量数据全是草稿态，开着即全落空） |

## 影响范围

- **底座层**（`knowledge` 包）：新增 `KnowledgeVisibility` 端口；
  `ChromaKnowledgeRetriever` 增加可见性过滤；`KnowledgeConfiguration` 用
  `ObjectProvider` 延迟获取可见性（底座不依赖增强层）。
- **增强层**（`factory` 包）：`KnowledgeItem` / `KnowledgeItemRepository` /
  `KnowledgeWriter` / `CuratorService` / `ApprovalService` / `CuratorScheduler` /
  `CurationProperties` 行为变更；新增 `GovernedKnowledgeVisibility`、
  `KnowledgeDocumentId`。
- **Web 层**：新增 `KnowledgeGovernanceController` 与四个 DTO。

**向后兼容**：接口签名无破坏性变更；`KnowledgeItemRepository.update()`
是带默认实现的新增方法。行为变更集中在「条目状态流转」与「检索过滤」两处，
详见 D11 与规格增量。
