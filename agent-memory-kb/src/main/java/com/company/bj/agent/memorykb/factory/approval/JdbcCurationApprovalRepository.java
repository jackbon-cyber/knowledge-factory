package com.company.bj.agent.memorykb.factory.approval;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 基于 JdbcTemplate 的审核记录仓储实现。
 *
 * <p><b>只追加</b>：只有 INSERT，没有 UPDATE 或 DELETE ——
 * 审核是事件，事件发生过就是发生过的。
 *
 * <p><b>不标 {@code @Repository}</b>：Bean 由 {@code KnowledgeFactoryConfiguration} 显式装配。
 */
public class JdbcCurationApprovalRepository implements CurationApprovalRepository {

    /** 表名。 */
    private static final String TABLE = "kb_curation_approval";

    /** 插入语句。 */
    private static final String INSERT = "INSERT INTO " + TABLE
            + " (id, plan_id, decision, reviewer, decided_at, reason)"
            + " VALUES (?, ?, ?, ?, ?, ?)";

    /** 按方案标识查询，按审核时间先后排列。 */
    private static final String SELECT_BY_PLAN = "SELECT * FROM " + TABLE
            + " WHERE plan_id = ? ORDER BY decided_at ASC";

    /** 数据库访问入口。 */
    private final JdbcTemplate jdbc;

    /**
     * 构造仓储实现。
     *
     * @param dataSource 数据源
     */
    public JdbcCurationApprovalRepository(DataSource dataSource) {
        this.jdbc = new JdbcTemplate(dataSource);
    }

    @Override
    public void append(CurationApproval approval) {
        jdbc.update(INSERT,
                approval.id(), approval.planId(), approval.decision().name(),
                approval.reviewer(), Timestamp.from(approval.decidedAt()), approval.reason());
    }

    @Override
    public List<CurationApproval> findByPlanId(String planId) {
        return jdbc.query(SELECT_BY_PLAN, this::mapRow, planId);
    }

    /**
     * 结果集映射。
     *
     * @param rs     结果集
     * @param rowNum 行号
     * @return 审核记录
     * @throws SQLException 读取失败时抛出
     */
    private CurationApproval mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new CurationApproval(
                rs.getString("id"),
                rs.getString("plan_id"),
                ApprovalDecision.parse(rs.getString("decision")),
                rs.getString("reviewer"),
                rs.getTimestamp("decided_at").toInstant(),
                rs.getString("reason"));
    }
}
