# Tasks

## 1. 智能体注册表

- [x] 1.1 新建 `AgentRegistration`（上报方标识、业务域标识、显示名）与 `AgentRegistry` —— 登记、查询、列出；未注册时回落为缺省域 + 智能体名
- [x] 1.2 `AgentFactory` 新增按注册信息装配的重载 —— 上报方标识取自注册信息；保留既有重载不破坏
- [x] 1.3 `AgentRegistryTest` —— 登记后按上报方标识可查；未注册回落；同名不同上报方标识互不混淆

## 2. 缺口标记带域

- [x] 2.1 `KnowledgeFlag` 新增 `domainId` 字段与 `domainId()` 访问；新增按域查询的仓储方法
- [x] 2.2 `JdbcKnowledgeFlagRepository` 实现域字段的读写与按域查询
- [x] 2.3 `ReportKnowledgeGapTool` 上报时带上域标识 —— 取自注册信息，未注册回落缺省域
- [x] 2.4 `KnowledgeFlagRepositoryTest` —— 域字段持久化往返；按域查询只返回该域标记

## 3. 知识条目带域

- [x] 3.1 `KnowledgeItem` 新增 `domainId` 字段；`draft()` / `revised()` 接受域标识
- [x] 3.2 `JdbcKnowledgeItemRepository` 读写域字段；新增按域查询条目
- [x] 3.3 `KnowledgeDocumentId` 派生输入增加业务域 —— 文档标识由「业务域 + 主题」共同派生；缺省域下与既有结果一致
- [x] 3.4 `KnowledgeItemRepositoryTest` —— 域字段往返；缺省域回落；同主题跨域产生不同文档标识

## 4. 检索按域过滤

- [x] 4.1 `KnowledgeRetriever` 检索接口增加可选域参数 —— 不传域即不过滤，保持既有调用方兼容
- [x] 4.2 切片元数据写入时携带域标识 —— 域标识是检索维度，与 ADR D2 的治理元数据边界不冲突
- [x] 4.3 `ChromaKnowledgeRetriever` 把域条件下推到向量库 —— 不做「先取 topK 再剔除」，避免 topK 饥饿
- [x] 4.4 `ChromaKnowledgeRetrieverTest` —— 指定域只返回该域命中；不传域不过滤；跨域同名主题不互相命中

## 5. 策展按域分组

- [x] 5.1 `CurationGrouping` 分组键增加业务域 —— 同主题跨域不入同组；单域时结果与既有一致
- [x] 5.2 `CurationProposal` 新增 `domainId` —— 取自参与策展的标记；单条方案不混合多域
- [x] 5.3 跨域同名主题记为待人工裁决的冲突 —— 不自动合并、不自动裁决
- [x] 5.4 `CurationGroupingTest` —— 跨域同名主题分组隔离；同域同名仍同组；单域等价

## 6. 审核队列按域

- [x] 6.1 待审核队列查询支持按域过滤 —— 不指定域返回全部
- [x] 6.2 方案查询结果携带所属业务域 —— 审核者能识别每个方案的域
- [x] 6.3 `ApprovalServiceTest` —— 方案携带域标识；按域过滤只返回该域方案

## 7. 治理观测

- [x] 7.1 新建「缺口积压按域」视图 —— 每域报告待处理数与其中已超时的数量；无积压的域也要出现
- [x] 7.2 新建「策展运行状态按域」视图 —— 每域报告最近一次运行结果；从未策展过的域有可区分返回
- [x] 7.3 治理运维接口新增上述两个端点 + DTO —— 不直接暴露实体
- [x] 7.4 `GovernanceMultiDomainObservabilityTest` —— 各域计数正确；无积压域出现；从未策展的域可区分

## 8. 前端最小可用视图

- [x] 8.1 前端增加业务域切换 —— 与现有租户/主体切换并列，缺省域可回退
- [x] 8.2 前端增加治理观测视图 —— 展示按域的缺口积压与策展运行状态
- [x] 8.3 前端类型检查与单元测试通过

## 9. 存量数据与文档

- [x] 9.1 存量条目的域标识回填为缺省域 —— 靠列默认值兜底，无需逐条改写
- [x] 9.2 存量条目的文档标识重算 —— 缺省域下应与原值一致，不一致的数量必须为零
- [x] 9.3 README 补「多业务域接入」章节 —— 接入步骤、域语义（白名单式）、缺省域不是公共域
- [x] 9.4 `docs/adr/001-knowledge-factory-boundary.md` 补 D12 决策表 —— 域边界、域标识落点、归纳跨域策略
- [x] 9.5 端到端验证 —— `MultiAgentScaleOutIT`：两个域各自上报、各自策展、互不污染；跨域同名主题被拦截
