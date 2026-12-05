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
**一行未改**。增强层是纯增量的：新增四张治理表、新增一个上报工具、
新增一套策展能力，现有知识库行为完全不变。

> 底座代码以子目录形式随本仓库一起管理，方便单仓构建与版本对齐。
> 若要独立演进，可将 `agent-memory-kb/` 抽为独立仓库并改用依赖引入。

## 核心纪律

> **干活的不改库，改库的不干活。**

不靠提示词约束，不靠运行时角色检查，靠**工具装配隔离** ——
业务智能体的工具集合里根本不装写库工具。

| 实现方式 | 可靠？ | 为什么 |
|---|---|---|
| 提示词约束 | ❌ | 模型会忘，会漂移 |
| 运行时 `if (isCurator())` | ❌ | 靠每个调用点记得判断，漏一个就破了 |
| **工具装配隔离** | ✅ | 不装配 = 物理上不具备这个能力 |

结构性验证入口：`WriteDisciplineTest`

## 目录结构

```
knowledge-factory/
├── agent-memory-kb/                 # 知识底座 + 增强层（Spring Boot 3.3.5 + AgentScope 2.0.4）
│   └── src/main/java/.../
│       ├── factory/                 # 知识工厂增强层
│       │   ├── flag/                # 缺口标记（业务轨）
│       │   ├── trace/               # 运行轨迹采集
│       │   ├── item/                # 知识条目治理元数据
│       │   ├── curator/             # 策展（唯一写入点）
│       │   └── provenance/          # 信源权威判定
│       ├── knowledge/               # 既有：摄取、切片、嵌入、检索（零改动）
│       ├── chroma/                  # 既有：向量库客户端（零改动）
│       ├── memory/                  # 既有：四层记忆（零改动）
│       └── agent/                   # 既有：智能体装配（增量改造）
├── docs/
│   ├── 架构说明.md                   # 双轨边界、三来源、七阶段、纪律实现位置
│   ├── 踩坑清单.md                   # 实施中真实踩到的坑
│   ├── GLOSSARY.md                  # 术语口径
│   └── adr/001-knowledge-factory-boundary.md
├── openspec/
│   └── changes/add-knowledge-factory-dual-track/   # 阶段一规格（spec / design / tasks）
└── docs/superpowers/plans/          # 实施计划
```

## 构建与验证

```powershell
cd agent-memory-kb

# 全量测试（333 个用例）
mvn -B test

# 阶段一核心闭环断言：同一个错误，第二轮不再犯
mvn -B test -Dtest=KnowledgeFactoryLoopIT

# 写入纪律的结构性验证
mvn -B test -Dtest=WriteDisciplineTest

# 策展的失败路径：没有权威信源就不改
mvn -B test -Dtest=CuratorServiceTest
```

规格校验：

```powershell
openspec validate add-knowledge-factory-dual-track --strict
```

## 运行

```powershell
cd agent-memory-kb
mvn spring-boot:run
```

默认端口 `8088`。需要的环境变量：

| 变量 | 说明 | 默认值 |
|---|---|---|
| `KB_DATASOURCE_URL` | 治理库数据源 | `jdbc:h2:mem:knowledge_factory` |
| `CHROMA_BASE_URL` | 向量库地址 | `http://localhost:8765` |
| `DASHSCOPE_API_KEY` | 嵌入与对话模型凭据 | 空 |

## 当前阶段

**阶段一已交付**（双轨骨架 + 治理元数据 + 手动策展 + 闭环 E2E）。

后续阶段见 `docs/架构说明.md` 的「七阶段」。阶段一的**已知缺口**
（缺跨条目归纳、两套存储一致性未校验、生产库选型待定）已显式记录在
`docs/架构说明.md` 与 `docs/踩坑清单.md`，未做掩饰。
