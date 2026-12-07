# 设计 · 阶段三治理闭环补全

## 1. 为什么补的是架构，不是代码

审计发现四条规格没有对应实现，但根因不在「漏写几行」。逐条追下去：

### 1.1 条目永远停在草稿态

写入路径只有一条：
`CuratorService` → `KnowledgeWriter.writeWithRelatedFlags()` → `KnowledgeItem.draft(...)` → `items.save()`

`draft()` 是唯一出口，`save()` 是纯 INSERT。想把草稿转生效就是「改已存在的行」，
`save()` 做不到。想把旧版本归档，同理。

**这不是漏实现，是没设计** —— 数据模型缺一个状态机。

### 1.2 版本链根本建不起来

更隐蔽的一个问题：`writeWithRelatedFlags()` 里
`String documentId = "kf-" + UUID.randomUUID()`。

文档标识随机 → 同一主题被策展两次 → 两条毫不相干的文档 →
`findEffectiveAt` 的窗口函数按 `document_id` 分组取在效版本，分组键各不相同 → **等于没有版本治理**。

也就是说，「生效条目被替代后转归档」这条规格在随机标识下**永远不可能被满足**。

### 1.3 治理与检索之间没有连接

治理字段（版本、生效时间、状态）刻意不进 Chroma metadata（ADR D2：
元数据列的初始化陷阱会在检索期才暴露）。于是向量库返回的命中里，
**没有任何信息能告诉调用方「这条是草稿 / 已生效 / 已被替代的旧版本」**。

「回答正确不代表引用正确」这个阶段三的核心命题，在业务轨上并没有被真正解决。

---

## 2. 三处补充

### 2.1 状态机

- `KnowledgeItem.activated()` / `archived()` —— 只做状态迁移，不做判断
  （判断权在闸门，迁移权在这里，两者不混）
- `KnowledgeItemRepository.update()` —— 与 `save()` 分开而不是合并：
  `save` 的语义是「新增一条记录」，混入更新后调用方会误以为「保存」是幂等全量覆盖
- 触发点：审核批准 = 人签字 = 确认可用（ADR D11）

### 2.2 版本链

`KnowledgeDocumentId.of(topic)` —— 主题规范化后取 SHA-256 前 16 位。

规范化口径与 `CurationGrouping.normalize` **完全一致**（折叠空白、去首尾空格，
不做大小写折叠与标点剥离）。理由：分组用一种规范化、生成标识用另一种，
同组的标记会落到不同文档，版本链又断了。

另外修正了 `KnowledgeItem.revised()` —— 它原先沿用旧条目标识，
而 `save()` 是纯 INSERT，**走修订分支必然主键冲突**。
且沿用标识会让后写入的行覆盖前一行，历史版本当场消失。
改为：生成新条目标识，`documentId` 不变。

### 2.3 治理 → 检索的连接

底座层新增端口 `KnowledgeVisibility`（含 `Permissive` 默认实现），
增强层提供 `GovernedKnowledgeVisibility`。

**依赖方向**：底座（`knowledge` 包）不能依赖增强层（`factory` 包），
所以 `KnowledgeConfiguration` 用 `ObjectProvider<KnowledgeVisibility>` 延迟获取。

**过滤时机：先检索后过滤**，不改 topK 语义。代价是被过滤掉的命中会占用 topK 名额 ——
这是有意的保守取舍：宁可少给，不可给错。

**治理侧为空时全部不可见**，而不是放行全部。后者会让草稿与归档条目重新漏进业务轨。

---

## 3. 三个容易踩的坑

### 3.1 存量数据会让过滤开关直接打死系统

阶段三此前的实现从不把条目推到 `ACTIVE`，所以**存量数据全是 `DRAFT`**。
过滤一开，业务轨检索会**全部落空** —— 那不是「更安全」，是「不可用」。

因此 `KB_GOVERNED_RETRIEVAL_ENABLED` **默认关闭**，且上线顺序必须是：
先跑存量数据迁移（把已审核通过的条目置为生效），再打开开关。

### 3.2 主题必须稳定，不能用标题

文档标识由主题派生。方案（`CurationProposal`）里没有主题字段 ——
`ApprovalService.resolveTopic()` 从**首条参与标记的描述**取主题，
因为那是策展分组时用的键。用标题代替不行：标题会随模型的措辞变化，
而主题必须稳定，否则同一主题的两次策展会落到两条不同文档上。

### 3.3 单条与归纳不能重复处理同一批标记

审核闸门开启时，单条路径处理过的标记**仍是待处理状态**（要等人批准）。
若归纳路径不排除它们，同一批标记会被两条路径各处理一次 ——
审核队列里出现两份重复方案。

决策：**单条优先**（调度器先跑单条再跑归纳），归纳路径接收
`excludedFlagIds` 排除已处理的标记。

---

## 4. 变更影响

| 影响的类 | 变更类型 | 向后兼容 | 调用方需配合 |
|---|---|---|---|
| `KnowledgeItemRepository` | 新增 `update()` | ✅ 新增 default 方法 | 无 |
| `KnowledgeItem` | 新增 `activated()` / `archived()`；`revised()` 改生成新标识 | ✅ 签名兼容，行为变更 | 依赖「修订沿用标识」的调用方需调整 |
| `KnowledgeWriter` | 写入路径增加归档旧版本；新增 `activate()` | ⚠️ 行为变更 | `CuratorService` 同步 |
| `ApprovalService` | 批准时激活条目 | ⚠️ 行为变更 | `ApprovalServiceTest` 断言更新 |
| `CuratorService` | 写入改走 `KnowledgeWriter`；闸门关闭时直接激活 | ⚠️ 行为变更 | — |
| `ChromaKnowledgeRetriever` | 命中按治理状态过滤 | ⚠️ 行为变更（开关默认关） | 开关打开后草稿不再命中 |
| `CuratorScheduler` | 追加归纳调用 | ✅ 默认关闭 | — |
| `KnowledgeVisibility` / `GovernedKnowledgeVisibility` / `KnowledgeDocumentId` | 新增 | ✅ 纯新增 | — |
| `KnowledgeGovernanceController` + 4 个 DTO | 新增 | ✅ 纯新增 | — |

**旧代码能否与新代码共存**：可以，但**不能混跑** ——
步骤 1 完成后条目才会开始流转到 `ACTIVE`；在此之前的存量数据全是 `DRAFT`，
业务轨过滤一开就会全部不可见。故过滤开关默认关闭。
