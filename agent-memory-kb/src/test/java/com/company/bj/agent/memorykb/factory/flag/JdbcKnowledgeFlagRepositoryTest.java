package com.company.bj.agent.memorykb.factory.flag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.company.bj.agent.memorykb.factory.domain.KnowledgeDomain;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

/**
 * 缺口标记仓储测试。
 *
 * <p>用 H2 内存库跑真实的 SQL —— 治理查询（按状态查、按时间排序）
 * 的正确性依赖 SQL 本身，mock 掉就测不出真问题。
 */
class JdbcKnowledgeFlagRepositoryTest {

    /** 标记仓储。 */
    private JdbcKnowledgeFlagRepository repository;

    /**
     * 每个用例前重建干净的表。
     */
    @BeforeEach
    void setUp() {
        DataSource dataSource = new SimpleDriverDataSource(new org.h2.Driver(),
            "jdbc:h2:mem:flagtest;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP TABLE IF EXISTS kb_flag");
        jdbc.execute("""
            CREATE TABLE kb_flag (
                id VARCHAR(36) PRIMARY KEY,
                agent_id VARCHAR(128) NOT NULL,
                domain_id VARCHAR(64) NOT NULL DEFAULT 'default',
                trace_id VARCHAR(36),
                issue_type VARCHAR(16) NOT NULL,
                description TEXT NOT NULL,
                suggestion TEXT,
                status VARCHAR(16) NOT NULL,
                created_at TIMESTAMP NOT NULL
            )""");
        repository = new JdbcKnowledgeFlagRepository(dataSource);
    }

    /**
     * 新标记初始为待处理状态。
     */
    @Test
    @DisplayName("新标记初始为待处理状态")
    void newFlagIsPending() {
        KnowledgeFlag flag = KnowledgeFlag.pending("f1", "business-agent", "t1",
                IssueType.MISSING, "缺一条营收口径", "建议用 A 口径", Instant.now());
        repository.save(flag);

        assertThat(repository.findById("f1")).isPresent();
        assertThat(repository.findById("f1").get().status()).isEqualTo(FlagStatus.PENDING);
    }

    /**
     * 按状态查询只返回该状态的标记。
     */
    @Test
    @DisplayName("按状态查询只返回该状态的标记")
    void findByStatusFiltersCorrectly() {
        repository.save(flag("f1", FlagStatus.PENDING));
        repository.save(flag("f2", FlagStatus.PENDING));
        repository.save(flag("f3", FlagStatus.RESOLVED));

        List<KnowledgeFlag> pending = repository.findByStatus(FlagStatus.PENDING);

        assertThat(pending).hasSize(2);
        assertThat(pending).extracting(KnowledgeFlag::id).containsExactlyInAnyOrder("f1", "f2");
    }

    /**
     * 按状态查询按上报时间升序 —— 最早的缺口优先处理。
     */
    @Test
    @DisplayName("按状态查询按上报时间升序")
    void findByStatusOrdersByCreatedAtAscending() {
        Instant base = Instant.parse("2026-01-01T00:00:00Z");
        repository.save(flag("f-late", FlagStatus.PENDING, base.plusSeconds(200)));
        repository.save(flag("f-early", FlagStatus.PENDING, base));
        repository.save(flag("f-mid", FlagStatus.PENDING, base.plusSeconds(100)));

        List<KnowledgeFlag> pending = repository.findByStatus(FlagStatus.PENDING);

        assertThat(pending).extracting(KnowledgeFlag::id)
                .containsExactly("f-early", "f-mid", "f-late");
    }

    /**
     * 置为已忽略后不再出现在待处理结果中。
     */
    @Test
    @DisplayName("置为已忽略后不再出现在待处理结果中")
    void ignoredFlagLeavesPendingQuery() {
        repository.save(flag("f1", FlagStatus.PENDING));

        boolean updated = repository.updateStatus("f1", FlagStatus.IGNORED);

        assertThat(updated).isTrue();
        assertThat(repository.findByStatus(FlagStatus.PENDING)).isEmpty();
        assertThat(repository.findById("f1").get().status()).isEqualTo(FlagStatus.IGNORED);
    }

    /**
     * 更新不存在的标记返回 false。
     */
    @Test
    @DisplayName("更新不存在的标记返回 false")
    void updateMissingFlagReturnsFalse() {
        assertThat(repository.updateStatus("nope", FlagStatus.RESOLVED)).isFalse();
    }

    /**
     * 缺少问题描述的标记被拒绝。
     */
    @Test
    @DisplayName("缺少问题描述的标记被拒绝")
    void blankDescriptionRejected() {
        assertThatThrownBy(() -> KnowledgeFlag.pending("f1", "agent", null,
                IssueType.MISSING, "  ", null, Instant.now()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("description");
    }

    /**
     * 非法的问题类型取值被拒绝。
     */
    @Test
    @DisplayName("非法的问题类型取值被拒绝")
    void illegalIssueTypeRejected() {
        assertThatThrownBy(() -> IssueType.parse("SOMETHING_ELSE"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("issue_type");
    }

    /**
     * 中文与枚举名两种写法都能解析。
     */
    @Test
    @DisplayName("中文与枚举名两种写法都能解析")
    void issueTypeAcceptsBothForms() {
        assertThat(IssueType.parse("缺失")).isEqualTo(IssueType.MISSING);
        assertThat(IssueType.parse("错误")).isEqualTo(IssueType.WRONG);
        assertThat(IssueType.parse("missing")).isEqualTo(IssueType.MISSING);
    }

    /**
     * 域字段持久化往返。
     */
    @Test
    @DisplayName("域字段持久化往返")
    void domainIdRoundTrips() {
        repository.save(KnowledgeFlag.pending("f1", "business-agent", "sales", null,
                IssueType.MISSING, "缺一条营收口径", null, Instant.now()));

        assertThat(repository.findById("f1").orElseThrow().domainId()).isEqualTo("sales");
    }

    /**
     * 未指定域时回落为缺省域。
     */
    @Test
    @DisplayName("未指定域时回落为缺省域")
    void blankDomainFallsBackToDefault() {
        repository.save(KnowledgeFlag.pending("f1", "business-agent", "  ", null,
                IssueType.MISSING, "缺一条营收口径", null, Instant.now()));

        assertThat(repository.findById("f1").orElseThrow().domainId())
                .isEqualTo(KnowledgeDomain.DEFAULT_DOMAIN_ID);
    }

    /**
     * 按域查询只返回该域标记 —— 缺省域不是公共域。
     */
    @Test
    @DisplayName("按域查询只返回该域标记")
    void findByStatusAndDomainFiltersCorrectly() {
        repository.save(domainedFlag("f1", "sales"));
        repository.save(domainedFlag("f2", "finance"));
        repository.save(KnowledgeFlag.pending("f3", "business-agent", null, null,
                IssueType.MISSING, "缺一条通用口径", null, Instant.now()));

        assertThat(repository.findByStatusAndDomain(FlagStatus.PENDING, "sales")).hasSize(1);
        assertThat(repository.findByStatusAndDomain(FlagStatus.PENDING, "sales").get(0).id())
                .isEqualTo("f1");
        assertThat(repository.findByStatusAndDomain(FlagStatus.PENDING, "finance")).hasSize(1);
        // 缺省域不吸收其他域的标记
        assertThat(repository.findByStatusAndDomain(FlagStatus.PENDING,
                KnowledgeDomain.DEFAULT_DOMAIN_ID)).hasSize(1);
        assertThat(repository.findByStatusAndDomain(FlagStatus.PENDING, "unknown")).isEmpty();
    }

    /**
     * 构造一条测试用标记。
     *
     * @param id     标识
     * @param status 状态
     * @return 标记
     */
    private KnowledgeFlag flag(String id, FlagStatus status) {
        return flag(id, status, Instant.now());
    }

    /**
     * 构造一条属于指定业务域的标记。
     *
     * @param id       标识
     * @param domainId 业务域标识
     * @return 标记
     */
    private KnowledgeFlag domainedFlag(String id, String domainId) {
        return KnowledgeFlag.pending(id, "business-agent", domainId, null,
                IssueType.MISSING, "缺一条营收口径", null, Instant.now());
    }

    /**
     * 构造一条测试用标记。
     *
     * @param id        标识
     * @param status    状态
     * @param createdAt 上报时间
     * @return 标记
     */
    private KnowledgeFlag flag(String id, FlagStatus status, Instant createdAt) {
        return new KnowledgeFlag(id, "business-agent", "t1", IssueType.MISSING,
                "缺一条营收口径", null, status, createdAt);
    }
}
