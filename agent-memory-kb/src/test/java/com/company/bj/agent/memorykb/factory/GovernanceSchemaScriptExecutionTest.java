package com.company.bj.agent.memorykb.factory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/**
 * 治理存储建表脚本的<b>语法可执行性</b>验证。
 *
 * <p><b>为什么要做这一层验证</b>：CI 环境通常没有 PostgreSQL 与 MySQL 实例，
 * 只断言脚本内容能挡不住语法错误。而建表脚本写错的后果是
 * <b>应用启动失败</b> —— 在生产环境发现代价极高。
 *
 * <p><b>用 H2 的兼容模式做语法验证</b>：H2 的 {@code MODE=PostgreSQL}
 * 与 {@code MODE=MySQL} 会按对应方言解析 DDL，能挡掉绝大多数语法问题
 * （列类型不合法、索引语法不支持、括号不配对等）。
 * 它<b>不能</b>完全替代真实数据库的验证 —— 那是部署时的冒烟测试。
 *
 * <p><b>注意脚本内的分号切分</b>：DDL 脚本用 {@code ;} 分隔语句，
 * 这里按分号切分后逐条执行，与 Spring 的
 * {@code ScriptUtils} 默认分隔符行为一致。
 */
class GovernanceSchemaScriptExecutionTest {

    /** 期望建成的表（H2 的 information_schema 返回大写表名）。 */
    private static final List<String> EXPECTED_TABLES = List.of(
            "KB_FLAG", "KB_AGENT_TRACE", "KB_KNOWLEDGE_ITEM", "KB_CURATOR_RUN",
            "KB_CURATION_PLAN", "KB_CURATION_APPROVAL", "KB_CURATOR_LOCK");

    /**
     * H2 的 PostgreSQL 兼容模式能执行 PostgreSQL 脚本。
     */
    @Test
    @DisplayName("PostgreSQL 脚本在兼容模式下可执行并建成全部治理表")
    void postgresScriptExecutesInCompatibleMode() {
        List<String> tables = executeScript("MODE=PostgreSQL", "db/schema-postgresql.sql");
        assertThat(tables).containsAll(EXPECTED_TABLES);
    }

    /**
     * H2 的 MySQL 兼容模式能执行 MySQL 脚本。
     */
    @Test
    @DisplayName("MySQL 脚本在兼容模式下可执行并建成全部治理表")
    void mysqlScriptExecutesInCompatibleMode() {
        List<String> tables = executeScript("MODE=MySQL", "db/schema-mysql.sql");
        assertThat(tables).containsAll(EXPECTED_TABLES);
    }

    /**
     * H2 脚本在默认模式下可执行。
     */
    @Test
    @DisplayName("H2 脚本在默认模式下可执行并建成全部治理表")
    void h2ScriptExecutesInDefaultMode() {
        List<String> tables = executeScript("", "db/schema-h2.sql");
        assertThat(tables).containsAll(EXPECTED_TABLES);
    }

    /**
     * 脚本重复执行不报错 —— 建表脚本必须幂等，否则应用重启会失败。
     */
    @Test
    @DisplayName("建表脚本重复执行不报错")
    void scriptsAreIdempotent() {
        assertThatCode(() -> {
            String url = "jdbc:h2:mem:idem_" + System.nanoTime() + ";DB_CLOSE_DELAY=-1";
            executeScriptIn(url, "db/schema-h2.sql");
            executeScriptIn(url, "db/schema-h2.sql");
            executeScriptIn(url, "db/schema-h2.sql");
        }).doesNotThrowAnyException();
    }

    /**
     * 在指定模式下执行脚本并返回建成的表名。
     *
     * @param mode H2 兼容模式，可为空串
     * @param path 脚本路径
     * @return 表名列表
     */
    private List<String> executeScript(String mode, String path) {
        String url = "jdbc:h2:mem:schema_" + System.nanoTime()
                + ";DB_CLOSE_DELAY=-1" + (mode.isEmpty() ? "" : ";" + mode);
        return executeScriptIn(url, path);
    }

    /**
     * 在指定连接上执行脚本并返回建成的表名。
     *
     * @param url  数据库连接串
     * @param path 脚本路径
     * @return 表名列表
     */
    private List<String> executeScriptIn(String url, String path) {
        String script = read(path);
        List<String> statements = splitStatements(script);
        try (Connection connection = DriverManager.getConnection(url, "sa", "")) {
            for (String sql : statements) {
                try (Statement statement = connection.createStatement()) {
                    statement.execute(sql);
                }
            }
            return listTables(connection);
        } catch (SQLException e) {
            throw new IllegalStateException("执行建表脚本失败：" + path, e);
        }
    }

    /**
     * 列出当前库中的表名。
     *
     * @param connection 连接
     * @return 表名列表
     */
    private List<String> listTables(Connection connection) throws SQLException {
        List<String> tables = new ArrayList<>();
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT table_name FROM information_schema.tables "
                             + "WHERE table_schema = 'PUBLIC'")) {
            while (rs.next()) {
                tables.add(rs.getString(1).toUpperCase());
            }
        }
        return tables;
    }

    /**
     * 把脚本切成可执行语句。
     *
     * <p>按分号切分并忽略注释行 —— 与 Spring {@code ScriptUtils} 的行为一致。
     *
     * @param script 脚本全文
     * @return 语句列表
     */
    private List<String> splitStatements(String script) {
        List<String> statements = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String line : script.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("--")) {
                continue;
            }
            current.append(line).append('\n');
            if (trimmed.endsWith(";")) {
                String sql = current.toString().trim();
                statements.add(sql.substring(0, sql.length() - 1));
                current.setLength(0);
            }
        }
        String tail = current.toString().trim();
        if (!tail.isEmpty()) {
            statements.add(tail);
        }
        return statements;
    }

    /**
     * 读取类路径资源内容。
     *
     * @param path 资源路径
     * @return 文件文本
     */
    private String read(String path) {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读取建表脚本失败：" + path, e);
        }
    }
}
