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
```

**治理元数据落关系库，不进向量库 metadata** —— 版本的生效时间需要时间过滤与事务。

**信源不可读时宁可不改** —— 「先改了再说」正是错误自我强化的起点。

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

**核心验收断言不依赖任何外部服务** —— `CurationGateLoopIT` 与
`KnowledgeFactoryLoopIT` 只用 H2，在 CI 上永远真实执行：

```
定时触发 → 产出待审核方案 → 知识库未被修改（闸门拦住）
          ↓
    人工审核批准 → 写入知识库 + 标记置为已解决
          ↓
驳回路径：知识库未被修改 + 方案内容保留可再提交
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

> **关于单信源退化路径**：阶段三 D4 移除了「恰好只有一个权威信源就用它」的分支。
> 留着它，主题匹配就永远得不到真正验证 ——
> 因为它会让「配错了主题映射」看起来「好像能跑」。
> 默认关闭 = 立刻暴露配置缺失；保留开关 = 迁移期不炸。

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
