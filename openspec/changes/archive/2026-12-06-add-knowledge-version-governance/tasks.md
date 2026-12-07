# Tasks

## 1. 治理存储双栈（方言分发）

- [x] 1.1 新建 `resources/db/schema-h2.sql`（从现有 `schema.sql` 迁移，保留 H2 语义：`CLOB` / `BOOLEAN` / `CREATE INDEX IF NOT EXISTS`），删除原 `schema.sql`，验证 H2 启动后全部治理表与索引创建成功且 `mvn test` 通过
- [x] 1.2 新建 `resources/db/schema-postgresql.sql`（`CLOB`→`TEXT`，`BOOLEAN` 原生，`CREATE INDEX IF NOT EXISTS` 保留），验证脚本语法经 PostgreSQL 校验通过
- [x] 1.3 新建 `resources/db/schema-mysql.sql`（`CLOB`→`LONGTEXT`，`BOOLEAN`→`TINYINT(1)`，索引用 `DELIMITER` 包裹的匿名块查 `information_schema` 后幂等创建），验证脚本语法经 MySQL 8 校验通过
- [x] 1.4 `application.yml` 的 `spring.sql.init.schema-locations` 改为 `classpath:db/schema-${KB_DB_DIALECT:h2}.sql`，新增 `KB_DB_DIALECT` 说明注释，验证三种取值均能选中文档
- [x] 1.5 `pom.xml` 新增 `org.postgresql:postgresql` 与 `com.mysql:mysql-connector-j`（`runtime` 作用域，不加 `optional`），验证 `mvn -q compile` 通过且依赖树中两者 scope 为 runtime
- [x] 1.6 新增 `KnowledgeFactoryConfigurationTest` 用例：分别以 h2 / postgresql / mysql 三种方言值装配上下文，验证均能选出对应脚本文件（**只断言脚本选择，不真连库**）

## 2. 生效时间过滤检索

- [x] 2.1 `KnowledgeItemRepository` 新增 `findEffectiveAt(Instant at)` 与 `findEffectiveAt(Instant at, ItemStatus status)`，SQL 取每个 `document_id` 下 `effective_from <= ?` 的最大版本行，验证 H2 上「查 2 月只命中 v1 不命中 v2」用例通过
- [x] 2.2 `JdbcKnowledgeItemRepository` 实现上述两个方法，复用既有 `mapRow` 与 `SELECT_LATEST` 风格，验证 `JdbcKnowledgeItemRepositoryTest` 新增用例通过（含「无生效版本返回空列表」失败路径）
- [x] 2.3 `CuratorService` 新增 `effectiveItemsAt(Instant at)` 入口，验证单元测试覆盖「返回在效条目」与「尚未生效条目被排除」两条路径

## 3. 跨条目归纳

- [x] 3.1 新建 `factory/curator/CurationGrouping.java` —— 主题规范化与分组（折叠空白、去除首尾空格），不引入向量相似度，验证规范化用例通过
- [x] 3.2 新建 `factory/curator/CurationSynthesisService.java` —— 归纳编排：按主题分组多条标记、合并溯源引用、检测主张冲突，冲突时调用 `provenance.recordConflict()` 并**不产出条目**，验证「冲突只记录不裁决」失败路径通过
- [x] 3.3 `CuratorService` 接入归纳路径：单条标记走原路径，多条同主题标记走 `CurationSynthesisService`，归纳产出复用 `KnowledgeWriter` 同一写入路径，验证「归纳产出仍走审核闸门」用例通过
- [x] 3.4 归纳产出携带参与标记标识（扩展 `CurationProposal` 与 `CurationPlan` 增加参与标记列表字段），验证 `CurationProposalRepositoryTest` 新增用例通过
- [x] 3.5 `KnowledgeWriter` 支持一次写入关联多条标记并全部置为已解决，验证「多条标记均被置为已解决」用例通过

## 4. 溯源引用闭环与裁决结论

- [x] 4.1 `KnowledgeItemRepository` 新增 `findByDocumentId(String documentId)`（返回全部版本），验证新增用例通过
- [x] 4.2 新建 `factory/provenance/ProvenanceQueryService.java` —— 条目反查信源出处（信源标识、位置、引用时间），无溯源时给出可区分说明，验证「缺少溯源返回空结果且说明可区分」失败路径通过
- [x] 4.3 `ProvenanceService.resolveConflict()` 的裁决结论接入条目溯源 —— 新增 `resolveConflictRef(topic)` 返回可写入 `SourceRef` 的裁决引用，验证「裁决结论可写入新产出条目溯源」用例通过且冲突记录保留

## 5. 标记状态流转与老化清理

- [x] 5.1 `FlagStatus` 新增 `STALE`（已失效）态，验证 `parse("STALE")` 用例通过且 `parse` 对非法值仍抛异常
- [x] 5.2 `KnowledgeFlagRepository` 新增 `findCreatedBefore(Instant threshold)`，验证新增用例通过
- [x] 5.3 新建 `factory/flag/FlagAgingService.java` —— 老化清理（只改状态不删记录），验证「达到阈值变已失效 / 未达阈值不变 / 记录内容保留」三条用例通过
- [x] 5.4 策展读取待处理标记时排除已失效标记（`FlagStatus.PENDING` 查询天然排除，确认并补测试），验证用例通过

## 6. 一致性校验（脱节巡检）

- [x] 6.1 新建 `factory/consistency/ConsistencyReport.java` —— 巡检结果（脱节数量、双向脱节文档标识列表、向量库是否可用），验证结果对象的构造与取值用例通过
- [x] 6.2 新建 `factory/consistency/ConsistencyAuditor.java` —— 只读巡检：取关系库全部 `document_id` 与向量库全部文档标识求差集，输出双向脱节列表，验证「关系库有向量库无」「向量库有关系库无」「完全一致无脱节」三条用例通过
- [x] 6.3 向量库不可用时巡检结果显式标记「无法检查」，不与「已确认无脱节」混淆，验证失败路径用例通过
- [x] 6.4 巡检结果导出为可读报告（不含向量内容与知识正文），验证报告内容用例通过

## 7. 主题到信源精确匹配接入主路径

- [x] 7.1 `CuratorService.findAuthoritativeSource()` 移除「只有一个权威信源就用它」的退化分支，改由 `KB_ALLOW_SINGLE_SOURCE_FALLBACK`（默认 `false`）控制，验证「主题未登记信源时保持待处理」用例通过
- [x] 7.2 `CuratorService` 新增 `pendingFlagsWithoutSource()` 返回「有标记但无信源」的标记列表，验证用例通过
- [x] 7.3 `ProvenanceService` 主题匹配结果接入策展主路径（`findAuthoritativeSourceFor` 已是精确匹配，确认调用点并补测试），验证「按主题精确匹配信源」用例通过

## 8. 装配与集成

- [x] 8.1 `KnowledgeFactoryConfiguration` 装配新增组件（归纳服务、巡检服务、老化清理服务），依赖保持单向，验证 `AgentWiringTest` 与 `WriteDisciplineTest` 通过
- [x] 8.2 `application.yml` 新增 `KB_ALLOW_SINGLE_SOURCE_FALLBACK` 与老化清理阈值配置项，验证 `ConfigurationDefaultsTest` 默认值断言通过
- [x] 8.3 全量回归 `mvn test`，验证阶段一、阶段二既有测试全部通过

## 9. 文档

- [x] 9.1 更新 `README.md` 的存储章节，写明三种方言的选择方式与各自建表脚本，验证文档中的命令与实际配置项名一致
- [x] 9.2 更新 `docs/adr/001-knowledge-factory-boundary.md`，记录阶段三的架构决策（生效时间区间查询、主题分组归纳、只读巡检、方言分发）与「暂不抽仓」的决策，验证 ADR 编号连续且理由与 design.md 一致

## Workflow follow-up

- 阶段一、阶段二变更在阶段三全部实现完成并通过回归后归档（用户已确认「都实现完都归档」）。
- 抽仓（`agent-memory-kb` 拆为独立仓库）暂不执行，拆分方案记录在 ADR，作为阶段四议题。
