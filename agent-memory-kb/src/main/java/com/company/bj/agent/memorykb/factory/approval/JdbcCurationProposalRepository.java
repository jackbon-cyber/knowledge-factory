package com.company.bj.agent.memorykb.factory.approval;

import com.company.bj.agent.memorykb.factory.GovernanceJson;
import com.company.bj.agent.memorykb.factory.domain.KnowledgeDomain;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 基于 JdbcTemplate 的修复方案仓储实现。
 *
 * <p><b>不标 {@code @Repository}</b>：Bean 由 {@code KnowledgeFactoryConfiguration} 显式装配。
 * 若同时标注，组件扫描会再建一个同类型 Bean，注入点就会出现歧义。
 */
public class JdbcCurationProposalRepository implements CurationProposalRepository {

    /** 表名。 */
    private static final String TABLE = "kb_curation_plan";

    /** 插入语句。 */
    private static final String INSERT = "INSERT INTO " + TABLE
            + " (id, flag_id, domain_id, title, content, source_id, trace_id, status,"
            + " submitted_at, written_at, failure_reason, related_flag_ids)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    /** 更新语句 —— 方案状态流转时使用。 */
    private static final String UPDATE = "UPDATE " + TABLE
            + " SET title = ?, content = ?, source_id = ?, trace_id = ?, status = ?,"
            + " submitted_at = ?, written_at = ?, failure_reason = ?, related_flag_ids = ?"
            + " WHERE id = ?";

    /** 按标识查询。 */
    private static final String SELECT_BY_ID = "SELECT * FROM " + TABLE + " WHERE id = ?";

    /** 按状态查询，按提交时间升序。 */
    private static final String SELECT_BY_STATUS = "SELECT * FROM " + TABLE
            + " WHERE status = ? ORDER BY submitted_at ASC LIMIT ?";

    /** 按状态与业务域查询，按提交时间升序。 */
    private static final String SELECT_BY_STATUS_AND_DOMAIN = "SELECT * FROM " + TABLE
            + " WHERE status = ? AND domain_id = ? ORDER BY submitted_at ASC LIMIT ?";

    /** 按标记查询。 */
    private static final String SELECT_BY_FLAG = "SELECT * FROM " + TABLE
            + " WHERE flag_id = ? ORDER BY submitted_at ASC";

    /** 按状态计数。 */
    private static final String COUNT_BY_STATUS = "SELECT COUNT(*) FROM " + TABLE
            + " WHERE status = ?";

    /** 数据库访问入口。 */
    private final JdbcTemplate jdbc;

    /** JSON 序列化器。 */
    private final ObjectMapper mapper;

    /**
     * 构造仓储实现。
     *
     * <p>不注入 mapper 的重载 —— 内部自建一个治理专用 mapper。
     * 保留它是为了不破坏既有调用方（单元测试与装配代码）。
     *
     * @param dataSource 数据源
     */
    public JdbcCurationProposalRepository(DataSource dataSource) {
        this(dataSource, GovernanceJson.newMapper());
    }

    /**
     * 构造仓储实现。
     *
     * @param dataSource 数据源
     * @param mapper     JSON 序列化器
     */
    public JdbcCurationProposalRepository(DataSource dataSource, ObjectMapper mapper) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.mapper = GovernanceJson.withJavaTime(mapper);
    }

    @Override
    public void save(CurationProposal plan) {
        int updated = jdbc.update(UPDATE,
                plan.title(), plan.content(), plan.sourceId(), plan.traceId(),
                plan.status().name(), Timestamp.from(plan.submittedAt()),
                plan.writtenAt() == null ? null : Timestamp.from(plan.writtenAt()),
                plan.failureReason(), writeRelatedFlagIds(plan.relatedFlagIds()), plan.id());
        if (updated == 0) {
            jdbc.update(INSERT,
                    plan.id(), plan.flagId(), plan.domainId(), plan.title(), plan.content(), plan.sourceId(),
                    plan.traceId(), plan.status().name(), Timestamp.from(plan.submittedAt()),
                    plan.writtenAt() == null ? null : Timestamp.from(plan.writtenAt()),
                    plan.failureReason(), writeRelatedFlagIds(plan.relatedFlagIds()));
        }
    }

    /**
     * 把参与归纳的标记标识序列化为 JSON。
     *
     * @param flagIds 标记标识列表
     * @return JSON 文本，无标识时返回 {@code null}
     */
    private String writeRelatedFlagIds(List<String> flagIds) {
        if (flagIds == null || flagIds.isEmpty()) {
            return null;
        }
        try {
            return mapper.writeValueAsString(flagIds);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("参与标记标识序列化失败", e);
        }
    }

    /**
     * 反序列化参与归纳的标记标识。
     *
     * @param json JSON 文本
     * @return 标记标识列表，无数据时返回空列表
     */
    private List<String> readRelatedFlagIds(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> ids = mapper.readValue(json, new TypeReference<List<String>>() {
            });
            return ids == null ? List.of() : ids;
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }

    @Override
    public Optional<CurationProposal> findById(String id) {
        List<CurationProposal> found = jdbc.query(SELECT_BY_ID, this::mapRow, id);
        return found.isEmpty() ? Optional.empty() : Optional.of(found.get(0));
    }

    @Override
    public List<CurationProposal> findByStatus(PlanStatus status, int limit) {
        return jdbc.query(SELECT_BY_STATUS, this::mapRow, status.name(), Math.max(0, limit));
    }

    @Override
    public List<CurationProposal> findByStatusAndDomain(PlanStatus status, int limit,
            String domainId) {
        if (domainId == null || domainId.isBlank()) {
            return findByStatus(status, limit);
        }
        String normalized = KnowledgeDomain.normalize(domainId);
        return jdbc.query(SELECT_BY_STATUS_AND_DOMAIN, this::mapRow,
                status.name(), normalized, Math.max(0, limit));
    }

    @Override
    public List<CurationProposal> findByFlagId(String flagId) {
        return jdbc.query(SELECT_BY_FLAG, this::mapRow, flagId);
    }

    @Override
    public long countByStatus(PlanStatus status) {
        Long count = jdbc.queryForObject(COUNT_BY_STATUS, Long.class, status.name());
        return count == null ? 0L : count;
    }

    /**
     * 结果集映射。
     *
     * @param rs     结果集
     * @param rowNum 行号
     * @return 方案
     * @throws SQLException 读取失败时抛出
     */
    private CurationProposal mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new CurationProposal(
                rs.getString("id"),
                rs.getString("flag_id"),
                rs.getString("domain_id"),
                rs.getString("title"),
                rs.getString("content"),
                rs.getString("source_id"),
                rs.getString("trace_id"),
                PlanStatus.parse(rs.getString("status")),
                toInstant(rs.getTimestamp("submitted_at")),
                toInstant(rs.getTimestamp("written_at")),
                rs.getString("failure_reason"),
                readRelatedFlagIds(rs.getString("related_flag_ids")));
    }

    /**
     * 时间戳转 Instant，空值返回空。
     *
     * @param timestamp 时间戳
     * @return 时刻
     */
    private Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
