# Proposal

## Why

阶段一 D8 明确把「跨条目归纳」留到阶段三：阶段一策展走单条处理，跨条目归纳需要多条标记累积才有意义。当时的判断是对的，但阶段二把「谁来按按钮」自动化、把审核闸门建起来之后，策展若仍只能单条处理，知识库的增长速度就仍然受限于**人工策展节奏**，而不是问题暴露速度 —— 治理闭环的吞吐没有跟上。

同时有四个已识别但未兑现的缺口挡在前面：

- `effective_from` 字段阶段一已备好，但**没有任何按时间过滤检索的入口** —— 「引用了旧版本」这个阶段一自认要解决的问题，实际上还堵着。
- `ProvenanceService.registerForTopic()` / `findAuthoritativeSourceFor()` 主题到信源的精确匹配**阶段一就已存在**，但策展主路径走的仍是「只有一个权威信源时就用它」的退化路径 —— 已有的能力没被接上。
- 关系库 `document_id` 与向量库 `document_id` 脱节**没有检测手段** —— 阶段一 D2 定下「先关系库、后向量库」的写入顺序来规避，但写了一半失败的情况没有巡检。
- 治理数据的存储方言绑死在 H2 上，`CLOB` / `BOOLEAN` / `CREATE INDEX IF NOT EXISTS` 三处让生产换库不是改个配置那么简单。

## What Changes

- **生效时间过滤检索**：按 `effective_from` 查询在给定时刻真正生效的知识版本，新增多条目与按文档两个维度的查询入口。
- **跨条目归纳**：把多条相关标记聚合为一条知识条目，这是策展轨相对业务轨的核心增量。冲突时**只记录不裁决** —— 沿用阶段一 `ProvenanceService.recordConflict()` 的既有纪律，裁决是人的判断，交由阶段二的审核闸门承接。
- **溯源引用闭环**：知识条目反查信源出处（含信源位置与引用时间）的能力补齐，并把已裁决的冲突结论写入条目溯源，使「引用正确」可被事后验证。
- **主题到信源精确匹配接入策展主路径**：移除单信源退化路径，策展按标记主题精确匹配权威信源。
- **标记状态流转与老化清理**：标记补充「已失效」状态，并支持按时间阈值清理老化标记，避免待处理队列被历史标记淹没。
- **一致性校验**：巡检关系库与向量库的 `document_id` 脱节，输出可定位的差异报告。
- **治理存储双栈**：治理存储支持 PostgreSQL 与 MySQL 8，建表脚本按方言分发，H2 保留为默认与测试库。
- **BREAKING**：策展「恰好只有一个权威信源时直接采用」的退化路径被移除。多信源部署下，此前依赖该路径被策展处理的标记将转为「保持待处理」，需显式登记主题到信源的映射。

## Capabilities

### New Capabilities
- `knowledge-version-governance`: 知识条目的版本与生效时间治理 —— 生效时间过滤检索、跨条目归纳、三态完整流转与归档可查、溯源引用闭环与裁决结论留痕。
- `knowledge-consistency-audit`: 治理存储与向量存储的一致性巡检 —— `document_id` 脱节检测与老化标记清理。
- `knowledge-governance-storage`: 治理元数据的存储可移植性 —— 建表脚本按数据库方言分发，治理存储可在 H2、PostgreSQL、MySQL 8 上运行。

### Modified Capabilities
- `knowledge-curation`: 策展的主题到信源匹配从「单信源退化路径」改为精确匹配；新增跨条目归纳这一策展产出路径。
- `knowledge-gap-flagging`: 标记状态取值扩展，增加「已失效」，并引入老化清理的触发条件。
- `knowledge-source-provenance`: 主题到信源的精确匹配从「可用能力」升级为「策展主路径依赖」，并要求已裁决冲突的结论可写入条目溯源。

## Impact

**受影响代码**

| 模块 | 变更 |
|---|---|
| `factory/item/` | `KnowledgeItemRepository` 增加按生效时间过滤的查询；`ItemStatus` 三态语义确认并补齐流转入口 |
| `factory/curator/` | `CuratorService` 匹配路径替换、跨条目归纳编排 |
| `factory/provenance/` | `ProvenanceService` 主题匹配结果接入策展主路径；裁决结论落条目溯源 |
| `factory/flag/` | `FlagStatus` 扩展「已失效」；老化清理方法 |
| `factory/consistency/`（新增） | 一致性巡检与老化清理的实现 |
| `resources/db/` | 建表脚本按 `h2` / `postgresql` / `mysql` 三方言拆分，配置项选择 |
| `resources/application.yml` | 新增 `KB_DB_DIALECT` 等参数化项 |

**可复用抽象（已搜索，未新建平行实现）**

- `KnowledgeItem.revised()` —— 版本递增与生效时间刷新已在，无需重写
- `KnowledgeItem.withStatus()` —— 状态流转骨架已在
- `KnowledgeItemRepository.findAllVersions()` —— 按版本查已在，只需加时间过滤重载
- `ProvenanceService.registerForTopic()` / `findAuthoritativeSourceFor()` —— 主题精确匹配已在，阶段三**接入**而非新建
- `ProvenanceService.recordConflict()` / `resolveConflict()` —— 冲突记录与裁决已在
- `FlagStatus` —— 已有 `PENDING` / `RESOLVED` / `IGNORED`，阶段三只增不改

**破坏性变更**

- 策展单信源退化路径移除（见 What Changes 的 BREAKING 条目）。向后兼容策略：该行为由 `KB_ALLOW_SINGLE_SOURCE_FALLBACK` 配置项控制，默认关闭，迁移期内可显式开启。

**依赖**

- 新增 PostgreSQL 与 MySQL 8 的 JDBC 驱动为 `runtime` 作用域的可选依赖，不进入默认 classpath。

**不改动**

- 向量库（Chroma）存储与检索层零改动。
- 审核闸门与调度器的行为不变 —— 阶段三只是给闸门多送一种产出物（跨条目归纳出的方案），闸门本身的审批语义不动。
