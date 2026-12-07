# knowledge-governance-storage Specification

## Purpose
治理元数据的存储可移植性。阶段一的建表脚本绑定 H2 方言 —— `CLOB`、`BOOLEAN`、
`CREATE INDEX IF NOT EXISTS` 三处让生产换库不是改个配置那么简单，而治理代码本身
是纯参数化 JDBC，完全不感知具体数据库。本能力让同一份治理代码可以在 H2、
PostgreSQL 与 MySQL 8 上运行，建表脚本按方言分发。

## Requirements

### Requirement: 建表脚本按数据库方言分发

系统 SHALL 提供按数据库方言分发的建表脚本，至少支持 H2、PostgreSQL 与 MySQL 8 三种方言。
系统 SHALL 根据配置项选择方言，SHALL NOT 依赖运行时探测。

#### Scenario: 选择 PostgreSQL 方言

- **WHEN** 系统以 PostgreSQL 方言初始化治理存储
- **THEN** 使用 PostgreSQL 语法的建表脚本被执行
- **AND** 全部治理表与索引创建成功

#### Scenario: 选择 MySQL 8 方言

- **WHEN** 系统以 MySQL 8 方言初始化治理存储
- **THEN** 使用 MySQL 语法的建表脚本被执行
- **AND** 全部治理表与索引创建成功

#### Scenario: 未指定方言时使用默认方言

- **WHEN** 系统初始化治理存储且未指定方言配置项
- **AND** 该方言为默认方言
- **THEN** 默认方言的建表脚本被执行

### Requirement: 治理代码对数据库方言无感

治理层的仓储实现 SHALL 使用参数化 JDBC 语句，SHALL NOT 在 SQL 语句中出现
数据库专有的专有语法。治理层 SHALL NOT 为不同数据库实现多套仓储。

#### Scenario: 同一套仓储在三种方言上运行

- **WHEN** 治理层仓储在 H2、PostgreSQL 与 MySQL 8 上分别运行相同的操作
- **THEN** 三者产生一致的行为结果

#### Scenario: SQL 语句不含数据库专有语法

- **WHEN** 审阅治理层仓储的 SQL 语句
- **THEN** 语句中不含数据库专有的专有语法

### Requirement: 方言选择由配置项控制

系统 SHALL 通过配置项选择治理存储的方言。配置项缺失时 SHALL 回落到默认方言。
配置项取值非法时 SHALL 使用默认方言并记录日志。

#### Scenario: 配置项指定方言

- **WHEN** 配置项指定了治理存储方言
- **THEN** 该方言的建表脚本被执行

#### Scenario: 配置项非法时的回落

- **WHEN** 配置项的方言取值非法
- **THEN** 系统使用默认方言初始化治理存储
- **AND** 系统记录一条说明取值的日志

### Requirement: 三种方言的表结构与索引语义一致

三种方言下的治理表 SHALL 具备相同的表、列、数据类型语义与索引。
索引 SHALL 覆盖状态查询、文档标识查询与生效时间查询三条主要访问路径。

#### Scenario: 三方言的治理表结构一致

- **WHEN** 分别在三种方言下创建治理表
- **THEN** 三者的表名与列名一致
- **AND** 三者的列语义一致

#### Scenario: 索引覆盖主要访问路径

- **WHEN** 审阅任一方言的建表脚本
- **THEN** 索引覆盖按状态查询、按文档标识查询与按生效时间查询
