package com.company.bj.agent.memorykb.factory.flag;

import com.company.bj.agent.memorykb.factory.domain.KnowledgeDomain;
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
 * 基于 JdbcTemplate 的缺口标记仓储实现。
 *
 * <p><b>为什么用 JdbcTemplate 而不是 JPA</b>：治理查询都是精确查询
 * （按状态查、按标识查），SQL 写死比 ORM 推导更直白；
 * 更重要的是，「先关系库后向量库」的写入顺序（design.md D2）
 * 需要调用方明确掌控，ORM 的隐式 flush 会让这个顺序变得含糊。
 *
 * <p><b>不标 {@code @Repository}</b>：本类的 Bean 由
 * {@code KnowledgeFactoryConfiguration} 显式装配。若同时标注，
 * 组件扫描会再建一个同类型 Bean，注入点就会出现「找到 2 个候选」的歧义。
 */
public class JdbcKnowledgeFlagRepository implements KnowledgeFlagRepository {

    /** 表名。 */
    private static final String TABLE = "kb_flag";

    /** 插入语句。 */
    private static final String INSERT = "INSERT INTO " + TABLE
            + " (id, agent_id, domain_id, trace_id, issue_type, description, suggestion,"
            + " status, created_at)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";

    /** 按标识查询。 */
    private static final String SELECT_BY_ID = "SELECT * FROM " + TABLE + " WHERE id = ?";

    /** 按状态查询，按上报时间升序 —— 最早的缺口优先处理。 */
    private static final String SELECT_BY_STATUS = "SELECT * FROM " + TABLE
            + " WHERE status = ? ORDER BY created_at ASC, id ASC";

    /** 按状态与业务域查询，按上报时间升序。 */
    private static final String SELECT_BY_STATUS_AND_DOMAIN = "SELECT * FROM " + TABLE
            + " WHERE status = ? AND domain_id = ? ORDER BY created_at ASC, id ASC";

    /** 更新状态。 */
    private static final String UPDATE_STATUS = "UPDATE " + TABLE + " SET status = ? WHERE id = ?";

    /** 按创建时间查询早于阈值的标记，按上报时间升序。 */
    private static final String SELECT_CREATED_BEFORE = "SELECT * FROM " + TABLE
            + " WHERE created_at < ? ORDER BY created_at ASC, id ASC";

    private final JdbcTemplate jdbc;

    /**
     * 构造仓储。
     *
     * @param dataSource 数据源
     */
    public JdbcKnowledgeFlagRepository(DataSource dataSource) {
        this.jdbc = new JdbcTemplate(dataSource);
    }

    @Override
    public void save(KnowledgeFlag flag) {
        jdbc.update(INSERT,
                flag.id(), flag.agentId(), flag.domainId(), flag.traceId(),
                flag.issueType().name(), flag.description(), flag.suggestion(),
                flag.status().name(), Timestamp.from(flag.createdAt()));
    }

    @Override
    public Optional<KnowledgeFlag> findById(String id) {
        List<KnowledgeFlag> found = jdbc.query(SELECT_BY_ID, this::mapRow, id);
        return found.isEmpty() ? Optional.empty() : Optional.of(found.get(0));
    }

    @Override
    public List<KnowledgeFlag> findByStatus(FlagStatus status) {
        return jdbc.query(SELECT_BY_STATUS, this::mapRow, status.name());
    }

    @Override
    public List<KnowledgeFlag> findByStatusAndDomain(FlagStatus status, String domainId) {
        return jdbc.query(SELECT_BY_STATUS_AND_DOMAIN, this::mapRow, status.name(),
                KnowledgeDomain.normalize(domainId));
    }

    @Override
    public List<KnowledgeFlag> findCreatedBefore(java.time.Instant threshold) {
        return jdbc.query(SELECT_CREATED_BEFORE, this::mapRow, Timestamp.from(threshold));
    }

    @Override
    public boolean updateStatus(String id, FlagStatus newStatus) {
        int affected = jdbc.update(UPDATE_STATUS, newStatus.name(), id);
        return affected > 0;
    }

    /**
     * 把结果集的一行映射为标记。
     *
     * @param rs 结果集
     * @param rowNum 行号
     * @return 标记
     * @throws SQLException 读取失败时抛出
     */
    private KnowledgeFlag mapRow(ResultSet rs, int rowNum) throws SQLException {
        Instant createdAt = rs.getTimestamp("created_at").toInstant();
        return new KnowledgeFlag(
                rs.getString("id"),
                rs.getString("agent_id"),
                rs.getString("domain_id"),
                rs.getString("trace_id"),
                IssueType.parse(rs.getString("issue_type")),
                rs.getString("description"),
                rs.getString("suggestion"),
                FlagStatus.parse(rs.getString("status")),
                createdAt);
    }

    /**
     * 把一组标记的标识取出来 —— 策展运行记录要记处理了哪些标记。
     *
     * @param flags 标记列表
     * @return 标识列表
     */
    public static List<String> idsOf(List<KnowledgeFlag> flags) {
        List<String> ids = new ArrayList<>(flags.size());
        for (KnowledgeFlag flag : flags) {
            ids.add(flag.id());
        }
        return ids;
    }
}
