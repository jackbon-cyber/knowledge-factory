# agent-memory-kb

基于 **AgentScope 2.0 (Java)** 与 **ChromaDB** 的四层记忆 + 知识库平台。

- **记忆层**：短期 / 长期 / 工作 / 情景四层记忆，作用域隔离由实现内部强制附加。
- **知识库**：基于 ChromaDB 的向量检索，支持按元数据过滤（AND / OR 逻辑）。
- **前端**：Vue 3 + Vite + TypeScript，与仓库既有栈一致。

---

## 0. 发布包（直接可运行）

构建可交付的 zip（可执行 jar + 启停脚本 + 源码）：

```powershell
powershell -ExecutionPolicy Bypass -File scripts\release\build-release.ps1 -MavenRepo "d:\tools\m2repo"
```

产出 `dist/agent-memory-kb-0.0.1-SNAPSHOT.zip`。解压后：

```powershell
powershell -ExecutionPolicy Bypass -File scripts\setup-chroma.ps1   # 一次性
powershell -ExecutionPolicy Bypass -File start.ps1                  # 启动
```

`start.ps1` 会拉起 ChromaDB、以 jar 方式启动后端、轮询 `/api/health`
直到就绪并打印访问地址。**前端界面已打进 jar，不需要单独部署，也不需要装 Node.js。**

发布脚本自检：

```powershell
powershell -ExecutionPolicy Bypass -File scripts\release\Test-ReleaseScripts.ps1
```

详细部署说明见 `scripts/release/README-部署.md`（随发布包一同分发）。

---

## 1. 前置依赖

| 组件 | 版本要求 | 说明 |
|---|---|---|
| JDK | 21 | `java -version` 需为 21 |
| Maven | 3.9.x | 需支持 `mvn spring-boot:run` |
| Node.js | 24 | 仅前端构建需要 |
| Python | 3.13 | ChromaDB 服务端运行环境 |
| chromadb | 1.5.9 | 由 `scripts/setup-chroma.ps1` 安装 |

> 本地工具链参考路径：JDK `d:\tools\jdk21\jdk-21`、Maven `d:\tools\maven\apache-maven-3.9.16`、
> Python `D:\Programs\Python\Python313`。
>
> 若默认 Maven 本地仓库为空，命令需追加 `-Dmaven.repo.local=d:\tools\m2repo`。

---

## 2. 环境变量

凭据**只从环境变量读取**，源码与配置文件中不存放真实 api key。

| 变量名 | 用途 | 默认值 |
|---|---|---|
| `DASHSCOPE_API_KEY` | 模型服务凭据（对话 + 嵌入） | 空（不设置则嵌入/对话不可用） |
| `CHROMA_BASE_URL` | Chroma 服务基址 | `http://localhost:8765` |
| `LLM_BASE_URL` | 模型服务 OpenAI 兼容模式基址 | `https://llm-xcr64b2x1zj64tsg.cn-beijing.maas.aliyuncs.com/compatible-mode/v1` |

PowerShell 示例：

```powershell
$env:DASHSCOPE_API_KEY = "<your-key>"
$env:CHROMA_BASE_URL  = "http://localhost:8765"
```

---

## 3. 启动顺序

### 3.1 安装 ChromaDB（一次性，可重复执行）

```powershell
cd agent-memory-kb
powershell -ExecutionPolicy Bypass -File scripts/setup-chroma.ps1
```

该脚本安装 `chromadb==1.5.9` 与 `msvc_runtime`（Rust bindings 运行时，缺失时 `import chromadb` 直接失败），
安装完成后会执行 `python -c "import chromadb"` 校验。

### 3.2 启动 Chroma 服务

```powershell
powershell -ExecutionPolicy Bypass -File scripts/chroma.ps1 start
```

脚本会先检测目标端口是否已有 Chroma 在监听：**已在运行则直接报告并跳过拉起**（幂等）。
启动成功后可校验：

```powershell
Invoke-WebRequest http://localhost:8765/api/v2/version
```

其它子命令：

```powershell
powershell -ExecutionPolicy Bypass -File scripts/chroma.ps1 status
powershell -ExecutionPolicy Bypass -File scripts/chroma.ps1 stop
```

### 3.3 启动后端

```powershell
mvn spring-boot:run
```

服务监听 `http://localhost:8088`。

### 3.4 启动前端

```powershell
cd frontend
npm install
npm run dev
```

---

## 4. 关键约定

- **Chroma v2 REST 基址**：`/api/v2/tenants/{tenant}/databases/{database}/collections/{collection_id}`，
  tenant 固定 `default_tenant`，database 固定 `default_database`。**不得使用 `/api/v1/*`**（v1 已 410 Gone）。
- **集合命名规则**：长度 3–512，字符集 `[a-zA-Z0-9._-]`，首尾须为字母数字。
- **默认集合**：知识库 `kb_main`，长期记忆 `mem_longterm`。
- **嵌入模型**：`qwen3.7-text-embedding`，维度 `1024`，批量大小 `32`。
- **对话模型**：`deepseek-v4.1-flash-1017`（不带 `vanchin/` 前缀，带前缀网关返回"产品未激活"）。
- **切片默认参数**：单片上限 `600` 字符，重叠 `90` 字符，分隔符优先级 段落 → 句子 → 字符。
- **查询向量缓存 TTL**：`60` 秒。

以上默认值同时存在于 `application.yml` 与 Java 配置类字段初始化中，由
`ConfigurationDefaultsTest` 钉住一致性。

---

## 4.1 多业务域接入

知识工厂支持多个业务域共用一套物理存储。域是**软边界** ——
靠应用层保证隔离，接入一个域不需要新增部署。

### 域的语义

| 概念 | 含义 |
|---|---|
| **白名单式过滤** | 指定了域就只返回该域的知识；**不指定域即不按域过滤**（返回全部）。这是刻意选的语义 —— 排除式会让「忘记传域参数」的调用方沉默地看到所有域的知识 |
| **缺省域不是公共域** | `default` 是「没分域」的那一档，有自己的规范体系。它**不会**吸收其他域的数据，也不会被其他域检索到 |
| **域不跨条目归纳** | 同名主题跨域出现时不合并、不各自产出 —— 记为待人工裁决的冲突 |

### 接入步骤

**1. 登记业务智能体** —— 上报方标识与业务域的绑定关系。

```java
AgentRegistry registry = new AgentRegistry();
registry.register(new AgentRegistration("sales-agent", "sales", "销售助手"));
registry.register(new AgentRegistration("finance-agent", "finance", "财务助手"));
```

未登记的智能体自动落到缺省域，上报方标识回落为智能体名 —— 单域部署的行为与引入注册表之前完全一致。

**2. 上报缺口时带上域标识** —— 域标识由上报方从注册信息取。

```java
AgentRegistration registration = registry.resolve(reporterId, agentName);
// registration.domainId() 即为上报方所属的业务域
```

**3. 检索时按域过滤**（可选）。

```http
POST /api/retrieval/search
{"query":"营收口径","filters":[],"logic":"AND","topK":10,"domainId":"sales"}
```

### 治理观测

```http
GET /api/governance/domains/backlog
GET /api/governance/domains/runs/status?domainId=sales
GET /api/curation/approval/queue?domainId=sales
```

- `/domains/backlog` —— 各域的缺口积压（待处理数 + 其中已超时数）。**无积压的域也会出现**，
  否则「有没有域被漏掉了」无从判断。
- `/domains/runs/status` —— 该域最近一次策展的运行状态。**「从未策展过」是可区分的**
  （`hasRun=false` + `failureReason="尚无运行记录"`）——
  「跑了但没产出」与「压根没被调度」要采取的行动完全不同。
- `/curation/approval/queue` —— 只看某个域的待审核方案。不同域的方案规范不同，
  混在一起审核者无从下手。

### 存量数据

存量条目的域标识由列默认值 `domain_id VARCHAR(64) NOT NULL DEFAULT 'default'` 兜底，
**不需要逐条改写**。缺省域下 `KnowledgeDocumentId` 的派生结果与阶段三一致
（不引入域前缀），因此存量条目的文档标识**不变** —— 回填不产生版本链断裂。

---

## 5. 构建与测试

```powershell
mvn test
mvn -Dtest=ConfigurationDefaultsTest test
```

本地仓库非默认位置时：

```powershell
mvn "-Dmaven.repo.local=d:\tools\m2repo" test
```

---

## 6. 目录结构

```
agent-memory-kb/
├── pom.xml                     # Maven 工程（Spring Boot 3.3.5 + AgentScope BOM）
├── data/chroma/                # Chroma 持久化目录（已 gitignore）
├── eval/                       # 评测集与语料
├── scripts/                    # Chroma 安装 / 启停 / 质量门禁脚本
├── src/main/java/com/company/bj/agent/memorykb/
│   ├── config/                 # ChromaProperties / EmbeddingProperties / MemoryProperties
│   ├── chroma/                 # Chroma REST 客户端与存储适配
│   ├── knowledge/              # 解析 / 切片 / 嵌入 / 检索
│   ├── memory/                 # 四层记忆
│   ├── agent/                  # Agent 装配
│   └── web/                    # REST 接口
├── src/main/resources/application.yml
└── frontend/                   # Vue 3 + Vite + TypeScript
```
