# Tasks

## 1. 条目状态机

- [x] 1.1 `KnowledgeItem` 新增 `activated(Instant)` 与 `archived(Instant)` —— 已归档条目不被重新激活、重复归档不刷新更新时间，验证 `KnowledgeItemStateMachineTest` 新增用例通过
- [x] 1.2 `KnowledgeItemRepository` 新增 `update(KnowledgeItem)` 默认方法（抛 `UnsupportedOperationException`），`JdbcKnowledgeItemRepository` 实现为 UPDATE 语句，验证 `JdbcKnowledgeItemRepositoryTest` 新增用例通过
- [x] 1.3 修正 `KnowledgeItem.revised()` —— 新版本生成**新的条目标识**，`documentId` 不变，验证「按文档标识查全部历史版本」能查到两行

## 2. 版本链

- [x] 2.1 新建 `KnowledgeDocumentId` —— 由主题规范化后哈希派生文档标识，规范化口径与 `CurationGrouping.normalize` 完全一致，验证同主题派生同一标识、空白差异不影响结果
- [x] 2.2 `KnowledgeWriter.writeWithRelatedFlags()` 走主题派生文档标识；同主题再次写入时先把旧版本 `update()` 为归档，验证 v1 归档、v2 生效

## 3. 状态流转的触发点

- [x] 3.1 `KnowledgeWriter.activate(itemId)` —— 只推进草稿，已生效不重复写库，验证单元测试通过
- [x] 3.2 `ApprovalService.writeToKnowledge()` 在批准后调用 `activate()` —— 批准即确认可用，验证 `ApprovalServiceTest` 断言条目为 `ACTIVE` 通过
- [x] 3.3 `CuratorService.curateOne()` 与 `curateSynthesized()` 在闸门关闭时直接激活条目 —— 否则「写但不审」会退化成「写完但业务轨看不见」
- [x] 3.4 `CuratorService.writeKnowledgeItem()` 改走 `KnowledgeWriter` 这一条唯一写入路径 —— 消除单条与归纳两条路径的行为分叉

## 4. 业务轨按治理状态过滤

- [x] 4.1 新建底座层端口 `KnowledgeVisibility`，含 `Permissive` 默认实现（全部放行），保证底座不依赖增强层
- [x] 4.2 新建 `GovernedKnowledgeVisibility` —— 按 `findEffectiveAt(at, ACTIVE)` 的文档标识集合过滤命中；文档标识优先取元数据 `document_id`，切片标识解析作兜底；治理侧为空时**全部不可见**而非放行全部
- [x] 4.3 `ChromaKnowledgeRetriever` 在检索后应用可见性过滤
- [x] 4.4 `KnowledgeConfiguration` 用 `ObjectProvider<KnowledgeVisibility>` 延迟装配，`KnowledgeFactoryConfiguration` 提供增强层实现
- [x] 4.5 新增开关 `KB_GOVERNED_RETRIEVAL_ENABLED`（默认**关闭**）与配置注释说明「上线前须先做存量数据迁移」

## 5. 归纳接主路径

- [x] 5.1 `CurationProperties` 新增 `crossItemSynthesisEnabled` 字段与兼容重载
- [x] 5.2 `CuratorService.curateSynthesized(limit, excludedFlagIds)` —— 排除已被单条路径处理的标记，验证「不重复处理」用例通过
- [x] 5.3 `CuratorScheduler.trigger()` 在单条策展之后追加归纳，归纳失败不影响单条结果
- [x] 5.4 归纳产出走主题派生文档标识并在闸门关闭时直接激活

## 6. 运维入口

- [x] 6.1 新建 `KnowledgeGovernanceController` —— 在效条目查询、按版本查回、溯源反查、一致性巡检、老化清理五个端点；不装配给任何智能体
- [x] 6.2 新建四个 DTO（`KnowledgeItemView` / `ConsistencyReportView` / `ProvenanceView` / `AgingResultView`）—— 不直接暴露实体
- [x] 6.3 `KnowledgeGovernanceControllerTest` —— 每个端点至少一条 happy path + 一条失败路径（10 个用例通过）

## 7. 存量数据迁移

- [x] 7.1 新建 `LegacyItemMigrationService` —— 把「已审核通过」的草稿条目置为生效；判据三选（草稿态 + 有 WRITTEN 方案 + 同文档无生效版本），宁可漏迁不可错迁
- [x] 7.2 提供 `preview()` 只读预览与 `migrate()` 执行两个入口，迁移幂等
- [x] 7.3 提供 `Mode.INCLUDE_UNREVIEWED` 模式 —— 仅适用于审核闸门关闭过的部署；参数非法时回退到保守模式
- [x] 7.4 治理运维接口新增「迁移预览」与「执行迁移」两个端点
- [x] 7.5 `LegacyItemMigrationServiceTest` —— 6 个用例覆盖：已审核的迁出、没审的不迁、激进模式、已有生效版本跳过、幂等、预览不改数据
- [x] 7.6 README 补「上线顺序：迁移必须在开过滤开关之前」与迁移判据说明

## 8. 端到端验证

- [x] 8.1 新建 `VersionGovernanceLoopIT` —— 覆盖「草稿 → 生效 → 被替代 → 归档」三态流转、版本链建立、业务轨过滤、归纳汇聚四条链路
- [x] 8.2 全量 `mvn -o test` 通过
- [x] 8.3 `mvn -o test -Dtest="*IT"` 通过（含新增 5 个用例）

## 9. 规格与文档回填

- [x] 9.1 `openspec/specs/knowledge-version-governance/spec.md` 补充「业务轨检索按治理状态过滤」需求与「归纳不重复处理」场景
- [x] 9.2 `docs/adr/001-knowledge-factory-boundary.md` 补 D11 决策表
- [x] 9.3 新增 `knowledge-governance-operations` 规格（运维接口）
