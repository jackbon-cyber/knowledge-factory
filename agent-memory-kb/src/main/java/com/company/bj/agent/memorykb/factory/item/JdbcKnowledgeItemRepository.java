package com.company.bj.agent.memorykb.factory.item;

import com.company.bj.agent.memorykb.factory.GovernanceJson;
import com.company.bj.agent.memorykb.factory.domain.KnowledgeDomain;
import com.company.bj.agent.memorykb.factory.provenance.SourceAuthority;
import com.company.bj.agent.memorykb.factory.provenance.SourceRef;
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
 * 基于 JdbcTemplate 的知识条目仓储实现。
 *
 * <p><b>不标 {@code @Repository}</b>：Bean 由 {@code KnowledgeFactoryConfiguration} 显式装配。
 * 若同时标注，组件扫描会再建一个同类型 Bean，注入点就会出现歧义。
 */
public class JdbcKnowledgeItemRepository implements KnowledgeItemRepository {

    /** 表名。 */
    private static final String TABLE = "kb_knowledge_item";

    /** 插入语句。 */
    private static final String INSERT = "INSERT INTO " + TABLE
            + " (id, document_id, domain_id, type, title, version, effective_from, status,"
            + " source_refs, updated_at)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    /** 按标识查询。 */
    private static final String SELECT_BY_ID = "SELECT * FROM " + TABLE + " WHERE id = ?";

    /** 更新已存在的条目。 */
    private static final String UPDATE = "UPDATE " + TABLE
            + " SET type = ?, title = ?, version = ?, effective_from = ?, status = ?,"
            + " source_refs = ?, updated_at = ? WHERE id = ?";

    /** 按文档标识查询最新版本。 */
    private static final String SELECT_LATEST = "SELECT * FROM " + TABLE
            + " WHERE document_id = ? ORDER BY version DESC LIMIT 1";

    /** 按状态查询。 */
    private static final String SELECT_BY_STATUS = "SELECT * FROM " + TABLE
            + " WHERE status = ? ORDER BY effective_from DESC";

    /** 按业务域查询。 */
    private static final String SELECT_BY_DOMAIN = "SELECT * FROM " + TABLE
            + " WHERE domain_id = ? ORDER BY effective_from DESC";

    /** 查全部历史版本。 */
    private static final String SELECT_VERSIONS = "SELECT * FROM " + TABLE
            + " WHERE document_id = ? ORDER BY version ASC";

    /**
     * 查询某时刻生效的条目。
     *
     * <p><b>过滤在窗口函数之前</b>：先按 {@code effective_from <= at} 缩小候选集，
     * 再在候选集内取每个文档的最大版本。若反过来（先取最大版本再过滤生效时间），
     * 一个 v2 生效于未来的条目会把 v1 挡掉 —— 查历史时刻时反而查不到在效的那一版。
     *
     * <p><b>用窗口函数而非分组后回表</b>：MySQL 8 与 PostgreSQL 12+ 均支持
     * {@code ROW_NUMBER() OVER (PARTITION BY ...)}，H2 亦支持 —— 三方言通用。
     * 不用 {@code GROUP BY + HAVING} 是因为后者在 H2 与 MySQL 的
     * 「宽松分组」行为不一致，容易在切换方言时静默返回错行。
     */
    private static final String SELECT_EFFECTIVE_AT = "SELECT * FROM ("
            + " SELECT i.*, ROW_NUMBER() OVER (PARTITION BY i.document_id"
            + " ORDER BY i.version DESC) AS rn FROM " + TABLE + " i"
            + " WHERE i.effective_from <= ?) t"
            + " WHERE t.rn = 1 ORDER BY t.effective_from DESC";

    /** 查询某时刻生效且状态为指定的条目。 */
    private static final String SELECT_EFFECTIVE_AT_BY_STATUS = "SELECT * FROM ("
            + " SELECT i.*, ROW_NUMBER() OVER (PARTITION BY i.document_id"
            + " ORDER BY i.version DESC) AS rn FROM " + TABLE + " i"
            + " WHERE i.effective_from <= ?) t"
            + " WHERE t.rn = 1 AND t.status = ? ORDER BY t.effective_from DESC";

    /** 查全部条目 —— 一致性巡检需要与向量库做差集。 */
    private static final String SELECT_ALL = "SELECT * FROM " + TABLE;

    /** 溯源引用的 JSON 反序列化目标。 */
    private static final TypeReference<List<SourceRef>> REF_LIST = new TypeReference<>() {
    };

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    /**
     * 构造仓储。
     *
     * @param dataSource 数据源
     * @param mapper     JSON 序列化器
     */
    public JdbcKnowledgeItemRepository(DataSource dataSource, ObjectMapper mapper) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.mapper = GovernanceJson.withJavaTime(mapper);
    }

    @Override
    public void save(KnowledgeItem item) {
        jdbc.update(INSERT,
                item.id(), item.documentId(), item.domainId(), item.type().name(), item.title(),
                item.version(), Timestamp.from(item.effectiveFrom()), item.status().name(),
                writeSourceRefs(item.sourceRefs()), Timestamp.from(item.updatedAt()));
    }

    @Override
    public void update(KnowledgeItem item) {
        jdbc.update(UPDATE,
                item.type().name(), item.title(), item.version(),
                Timestamp.from(item.effectiveFrom()), item.status().name(),
                writeSourceRefs(item.sourceRefs()), Timestamp.from(item.updatedAt()),
                item.id());
    }

    @Override
    public Optional<KnowledgeItem> findById(String id) {
        List<KnowledgeItem> found = jdbc.query(SELECT_BY_ID, this::mapRow, id);
        return found.isEmpty() ? Optional.empty() : Optional.of(found.get(0));
    }

    @Override
    public Optional<KnowledgeItem> findLatestByDocumentId(String documentId) {
        List<KnowledgeItem> found = jdbc.query(SELECT_LATEST, this::mapRow, documentId);
        return found.isEmpty() ? Optional.empty() : Optional.of(found.get(0));
    }

    @Override
    public List<KnowledgeItem> findByStatus(ItemStatus status) {
        return jdbc.query(SELECT_BY_STATUS, this::mapRow, status.name());
    }

    @Override
    public List<KnowledgeItem> findByDomain(String domainId) {
        return jdbc.query(SELECT_BY_DOMAIN, this::mapRow,
                KnowledgeDomain.normalize(domainId));
    }

    @Override
    public List<KnowledgeItem> findAllVersions(String documentId) {
        return jdbc.query(SELECT_VERSIONS, this::mapRow, documentId);
    }

    @Override
    public List<KnowledgeItem> findEffectiveAt(java.time.Instant at) {
        return jdbc.query(SELECT_EFFECTIVE_AT, this::mapRow, Timestamp.from(at));
    }

    @Override
    public List<KnowledgeItem> findEffectiveAt(java.time.Instant at, ItemStatus status) {
        return jdbc.query(SELECT_EFFECTIVE_AT_BY_STATUS, this::mapRow,
                Timestamp.from(at), status.name());
    }

    @Override
    public List<KnowledgeItem> findAll() {
        return jdbc.query(SELECT_ALL, this::mapRow);
    }

    /**
     * 把溯源引用序列化为 JSON。
     *
     * @param refs 溯源引用
     * @return JSON 文本，无引用时返回 {@code null}
     */
    private String writeSourceRefs(List<SourceRef> refs) {
        if (refs == null || refs.isEmpty()) {
            return null;
        }
        try {
            return mapper.writeValueAsString(refs);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("溯源引用序列化失败", e);
        }
    }

    /**
     * 反序列化溯源引用。
     *
     * @param json JSON 文本
     * @return 溯源引用列表
     */
    private List<SourceRef> readSourceRefs(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<SourceRef> refs = mapper.readValue(json, REF_LIST);
            return refs == null ? List.of() : refs;
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }

    /**
     * 把结果集的一行映射为条目。
     *
     * @param rs 结果集
     * @param rowNum 行号
     * @return 条目
     * @throws SQLException 读取失败时抛出
     */
    private KnowledgeItem mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new KnowledgeItem(
                rs.getString("id"),
                rs.getString("document_id"),
                rs.getString("domain_id"),
                ItemType.parse(rs.getString("type")),
                rs.getString("title"),
                rs.getInt("version"),
                rs.getTimestamp("effective_from").toInstant(),
                ItemStatus.parse(rs.getString("status")),
                readSourceRefs(rs.getString("source_refs")),
                rs.getTimestamp("updated_at").toInstant());
    }

    /**
     * 判断溯源引用中是否含有权威信源。
     *
     * <p>策展写入知识库的前提之一 —— 只有非权威信源时不应直接写入。
     *
     * @param refs 溯源引用
     * @return 是否含权威信源
     */
    public static boolean hasAuthoritativeSource(List<SourceRef> refs) {
        if (refs == null) {
            return false;
        }
        for (SourceRef ref : refs) {
            if (ref.authority() == SourceAuthority.AUTHORITATIVE) {
                return true;
            }
        }
        return false;
    }
}
