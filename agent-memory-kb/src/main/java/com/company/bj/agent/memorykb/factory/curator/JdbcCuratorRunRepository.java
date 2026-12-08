package com.company.bj.agent.memorykb.factory.curator;

import com.company.bj.agent.memorykb.factory.GovernanceJson;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 基于 JdbcTemplate 的策展运行记录仓储实现。
 *
 * <p><b>不标 {@code @Repository}</b>：Bean 由 {@code KnowledgeFactoryConfiguration} 显式装配。
 * 若同时标注，组件扫描会再建一个同类型 Bean，注入点就会出现歧义。
 */
public class JdbcCuratorRunRepository implements CuratorRunRepository {

    /** 表名。 */
    private static final String TABLE = "kb_curator_run";

    /** 插入语句。 */
    private static final String INSERT = "INSERT INTO " + TABLE
            + " (id, started_at, finished_at, flags_processed, knowledge_updated, domain_ids,"
            + " status, approval_gate_enabled)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)";

    /** 更新语句 —— 同一次运行的开始与结束两次落库，用 upsert 语义。 */
    private static final String UPDATE = "UPDATE " + TABLE
            + " SET finished_at = ?, flags_processed = ?, knowledge_updated = ?, domain_ids = ?,"
            + " status = ?, approval_gate_enabled = ?"
            + " WHERE id = ?";

    /** 按标识查询。 */
    private static final String SELECT_BY_ID = "SELECT * FROM " + TABLE + " WHERE id = ?";

    /** 列出全部。 */
    private static final String SELECT_ALL = "SELECT * FROM " + TABLE + " ORDER BY started_at DESC";

    /** 字符串列表的 JSON 反序列化目标。 */
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    /**
     * 构造仓储。
     *
     * @param dataSource 数据源
     * @param mapper     JSON 序列化器
     */
    public JdbcCuratorRunRepository(DataSource dataSource, ObjectMapper mapper) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.mapper = GovernanceJson.withJavaTime(mapper);
    }

    @Override
    public void save(CuratorRun run) {
        // 同一次运行会落库两次：开始时（无结束信息）与结束时（有结果）。
        // 用 upsert 语义处理，避免第二次落库撞主键。
        int updated = jdbc.update(UPDATE,
                run.finishedAt() == null ? null : Timestamp.from(run.finishedAt()),
                writeList(run.flagsProcessed()),
                writeList(run.knowledgeUpdated()),
                writeList(run.domainIds()),
                run.status() == null ? null : run.status().name(),
                run.approvalGateEnabled() == null ? null : run.approvalGateEnabled(),
                run.id());
        if (updated == 0) {
            jdbc.update(INSERT,
                    run.id(),
                    Timestamp.from(run.startedAt()),
                    run.finishedAt() == null ? null : Timestamp.from(run.finishedAt()),
                    writeList(run.flagsProcessed()),
                    writeList(run.knowledgeUpdated()),
                    writeList(run.domainIds()),
                    run.status() == null ? null : run.status().name(),
                    run.approvalGateEnabled() == null ? null : run.approvalGateEnabled());
        }
    }

    @Override
    public Optional<CuratorRun> findById(String id) {
        List<CuratorRun> found = jdbc.query(SELECT_BY_ID, this::mapRow, id);
        return found.isEmpty() ? Optional.empty() : Optional.of(found.get(0));
    }

    @Override
    public List<CuratorRun> findAll() {
        return jdbc.query(SELECT_ALL, this::mapRow);
    }

    /**
     * 把标识列表序列化为 JSON。
     *
     * @param values 标识列表
     * @return JSON 文本，空列表时返回 {@code null}
     */
    private String writeList(List<String> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        try {
            return mapper.writeValueAsString(values);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("策展运行记录序列化失败", e);
        }
    }

    /**
     * 反序列化标识列表。
     *
     * @param json JSON 文本
     * @return 标识列表
     */
    private List<String> readList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> values = mapper.readValue(json, STRING_LIST);
            return values == null ? List.of() : values;
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }

    /**
     * 把结果集的一行映射为运行记录。
     *
     * @param rs 结果集
     * @param rowNum 行号
     * @return 运行记录
     * @throws SQLException 读取失败时抛出
     */
    private CuratorRun mapRow(ResultSet rs, int rowNum) throws SQLException {
        Timestamp finished = rs.getTimestamp("finished_at");
        String status = rs.getString("status");
        boolean gateEnabled = rs.getBoolean("approval_gate_enabled");
        Boolean gateState = rs.wasNull() ? null : gateEnabled;
        return new CuratorRun(
                rs.getString("id"),
                rs.getTimestamp("started_at").toInstant(),
                finished == null ? null : finished.toInstant(),
                readList(rs.getString("flags_processed")),
                readList(rs.getString("knowledge_updated")),
                readList(rs.getString("domain_ids")),
                status == null ? null : CuratorRun.RunStatus.valueOf(status),
                gateState);
    }
}
