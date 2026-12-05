package com.company.bj.agent.memorykb.factory.trace;

import com.company.bj.agent.memorykb.factory.GovernanceJson;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 基于 JdbcTemplate 的运行轨迹仓储实现。
 *
 * <p><b>不标 {@code @Repository}</b>：Bean 由 {@code KnowledgeFactoryConfiguration} 显式装配。
 * 若同时标注，组件扫描会再建一个同类型 Bean，注入点就会出现歧义。
 */
public class JdbcAgentTraceRepository implements AgentTraceRepository {

    /** 表名。 */
    private static final String TABLE = "kb_agent_trace";

    /** 插入语句。 */
    private static final String INSERT = "INSERT INTO " + TABLE
            + " (id, agent_id, session_id, input, steps, output, created_at)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?)";

    /** 按标识查询。 */
    private static final String SELECT_BY_ID = "SELECT * FROM " + TABLE + " WHERE id = ?";

    /** 按发起方查询。 */
    private static final String SELECT_BY_AGENT = "SELECT * FROM " + TABLE
            + " WHERE agent_id = ? ORDER BY created_at DESC";

    /** 工具调用链的 JSON 反序列化目标。 */
    private static final TypeReference<List<TraceStep>> STEP_LIST = new TypeReference<>() {
    };

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    /**
     * 构造仓储。
     *
     * @param dataSource 数据源
     * @param mapper     JSON 序列化器，用于工具调用链的存取
     */
    public JdbcAgentTraceRepository(DataSource dataSource, ObjectMapper mapper) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.mapper = GovernanceJson.withJavaTime(mapper);
    }

    @Override
    public void save(AgentTrace trace) {
        jdbc.update(INSERT,
                trace.id(), trace.agentId(), trace.sessionId(), trace.input(),
                writeSteps(trace.steps()), trace.output(),
                Timestamp.from(trace.createdAt()));
    }

    @Override
    public Optional<AgentTrace> findById(String id) {
        List<AgentTrace> found = jdbc.query(SELECT_BY_ID, this::mapRow, id);
        return found.isEmpty() ? Optional.empty() : Optional.of(found.get(0));
    }

    @Override
    public List<AgentTrace> findByIds(Collection<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        // IN 子句用占位符拼，避免拼接用户输入导致注入
        String placeholders = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        String sql = "SELECT * FROM " + TABLE + " WHERE id IN (" + placeholders + ")";
        return jdbc.query(sql, this::mapRow, ids.toArray());
    }

    @Override
    public List<AgentTrace> findByAgentId(String agentId) {
        return jdbc.query(SELECT_BY_AGENT, this::mapRow, agentId);
    }

    /**
     * 把工具调用链序列化为 JSON。
     *
     * @param steps 步骤列表
     * @return JSON 文本，序列化为空时返回 {@code null}
     */
    private String writeSteps(List<TraceStep> steps) {
        if (steps == null || steps.isEmpty()) {
            return null;
        }
        try {
            return mapper.writeValueAsString(steps);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("工具调用链序列化失败", e);
        }
    }

    /**
     * 反序列化工具调用链。
     *
     * <p>解析失败时返回空列表而不是抛异常 —— 轨迹读不出来不该让策展整体崩掉，
     * 缺了调用链的轨迹仍然能提供输入与输出。
     *
     * @param json JSON 文本
     * @return 步骤列表
     */
    private List<TraceStep> readSteps(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<TraceStep> steps = mapper.readValue(json, STEP_LIST);
            return steps == null ? List.of() : steps;
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }

    /**
     * 把结果集的一行映射为轨迹。
     *
     * @param rs 结果集
     * @param rowNum 行号
     * @return 轨迹
     * @throws SQLException 读取失败时抛出
     */
    private AgentTrace mapRow(ResultSet rs, int rowNum) throws SQLException {
        Instant createdAt = rs.getTimestamp("created_at").toInstant();
        return new AgentTrace(
                rs.getString("id"),
                rs.getString("agent_id"),
                rs.getString("session_id"),
                rs.getString("input"),
                readSteps(rs.getString("steps")),
                rs.getString("output"),
                createdAt);
    }

    /**
     * 把一组轨迹的标识取出来。
     *
     * @param traces 轨迹列表
     * @return 标识列表
     */
    public static List<String> idsOf(List<AgentTrace> traces) {
        List<String> ids = new ArrayList<>(traces.size());
        for (AgentTrace trace : traces) {
            ids.add(trace.id());
        }
        return ids;
    }
}
