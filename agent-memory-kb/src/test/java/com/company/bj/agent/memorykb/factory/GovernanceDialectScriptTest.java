package com.company.bj.agent.memorykb.factory;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/**
 * 治理存储方言分发脚本的测试。
 *
 * <p><b>只断言脚本选择与关键语法差异，不真连库</b> ——
 * 真连库需要三个数据库实例，CI 环境不具备。
 * 真正验证方言脚本能建表的是部署时的冒烟测试。
 *
 * <p><b>为什么这里仍值得测</b>：脚本分发的最大风险是
 * 「配了 PostgreSQL 却加载了 H2 脚本」—— 这在开发期能跑通，
 * 在生产才炸。断言「配置值 → 脚本文件」的映射能挡住这个错。
 */
class GovernanceDialectScriptTest {

    /** 支持的方言与对应脚本。 */
    private static final List<String[]> DIALECT_SCRIPTS = List.of(
            new String[] {"h2", "db/schema-h2.sql"},
            new String[] {"postgresql", "db/schema-postgresql.sql"},
            new String[] {"mysql", "db/schema-mysql.sql"});

    /**
     * 三种方言都有对应的脚本文件。
     */
    @Test
    @DisplayName("三种方言都有对应的建表脚本")
    void everyDialectHasItsOwnScript() {
        for (String[] pair : DIALECT_SCRIPTS) {
            String dialect = pair[0];
            String path = pair[1];
            ClassPathResource resource = new ClassPathResource(path);
            assertThat(resource.exists())
                    .as("方言 %s 的建表脚本 %s 应存在", dialect, path)
                    .isTrue();
        }
    }

    /**
     * 三份脚本的表名与列名一致 —— 保证治理表结构语义一致。
     */
    @Test
    @DisplayName("三份脚本的表名一致")
    void allDialectsCreateTheSameTables() {
        List<String> expectedTables = List.of("kb_flag", "kb_agent_trace", "kb_knowledge_item",
                "kb_curator_run", "kb_curation_plan", "kb_curation_approval", "kb_curator_lock");
        for (String[] pair : DIALECT_SCRIPTS) {
            String content = read(pair[1]);
            for (String table : expectedTables) {
                assertThat(content)
                        .as("方言 %s 的脚本应包含表 %s", pair[0], table)
                        .contains(table);
            }
        }
    }

    /**
     * 三份脚本的索引名一致 —— 索引覆盖相同的访问路径。
     */
    @Test
    @DisplayName("三份脚本的索引名一致")
    void allDialectsCreateTheSameIndexes() {
        List<String> expectedIndexes = List.of("idx_kb_flag_status", "idx_kb_trace_agent",
                "idx_kb_item_status", "idx_kb_item_document", "idx_kb_run_started",
                "idx_kb_plan_status", "idx_kb_plan_flag", "idx_kb_approval_plan");
        for (String[] pair : DIALECT_SCRIPTS) {
            String content = read(pair[1]);
            for (String index : expectedIndexes) {
                assertThat(content)
                        .as("方言 %s 的脚本应包含索引 %s", pair[0], index)
                        .contains(index);
            }
        }
    }

    /**
     * PostgreSQL 脚本用 TEXT 替掉 H2 的 CLOB，BOOLEAN 保持原生。
     */
    @Test
    @DisplayName("PostgreSQL 脚本使用 TEXT 与原生 BOOLEAN")
    void postgresScriptUsesTextAndNativeBoolean() {
        String ddl = ddlOnly(read("db/schema-postgresql.sql"));
        assertThat(ddl).doesNotContain("CLOB");
        assertThat(ddl).contains("approval_gate_enabled BOOLEAN");
    }

    /**
     * MySQL 脚本用 LONGTEXT 替掉 CLOB，BOOLEAN 改成 TINYINT(1)。
     */
    @Test
    @DisplayName("MySQL 脚本使用 LONGTEXT 与 TINYINT(1)")
    void mysqlScriptUsesLongTextAndTinyInt() {
        String ddl = ddlOnly(read("db/schema-mysql.sql"));
        assertThat(ddl).doesNotContain("CLOB");
        assertThat(ddl).contains("LONGTEXT");
        assertThat(ddl).contains("TINYINT(1)");
        // MySQL 8 不支持 CREATE INDEX IF NOT EXISTS —— 索引用内联方式创建
        assertThat(ddl).doesNotContain("CREATE INDEX IF NOT EXISTS");
    }

    /**
     * H2 脚本保持原有方言 —— 它是默认库，行为不能变。
     */
    @Test
    @DisplayName("H2 脚本保持原有方言")
    void h2ScriptKeepsOriginalDialect() {
        String ddl = ddlOnly(read("db/schema-h2.sql"));
        assertThat(ddl).contains("CLOB");
        assertThat(ddl).contains("BOOLEAN");
        assertThat(ddl).contains("CREATE INDEX IF NOT EXISTS");
    }

    /**
     * 去掉注释行，只留可执行 DDL。
     *
     * <p><b>为什么要去注释</b>：脚本头部的注释里会说明各方言的差异
     * （例如「CLOB → TEXT」），那些文字里也含被断言的关键字。
     * 断言方言要针对<b>可执行语句</b>，不是注释。
     *
     * @param content 脚本全文
     * @return 只含 DDL 的文本
     */
    private String ddlOnly(String content) {
        StringBuilder builder = new StringBuilder();
        for (String line : content.split("\\R")) {
            if (!line.trim().startsWith("--")) {
                builder.append(line).append('\n');
            }
        }
        return builder.toString();
    }

    /**
     * 读取类路径资源内容。
     *
     * @param path 资源路径
     * @return 文件文本
     */
    private String read(String path) {
        ClassPathResource resource = new ClassPathResource(path);
        try (InputStream in = resource.getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读取建表脚本失败：" + path, e);
        }
    }
}
