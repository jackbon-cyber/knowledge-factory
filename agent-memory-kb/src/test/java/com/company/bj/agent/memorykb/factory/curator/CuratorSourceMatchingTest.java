package com.company.bj.agent.memorykb.factory.curator;

import static org.assertj.core.api.Assertions.assertThat;

import com.company.bj.agent.memorykb.factory.flag.FlagStatus;
import com.company.bj.agent.memorykb.factory.flag.IssueType;
import com.company.bj.agent.memorykb.factory.flag.JdbcKnowledgeFlagRepository;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlag;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlagRepository;
import com.company.bj.agent.memorykb.factory.item.JdbcKnowledgeItemRepository;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItemRepository;
import com.company.bj.agent.memorykb.factory.provenance.ProvenanceService;
import com.company.bj.agent.memorykb.factory.provenance.SourceAuthority;
import com.company.bj.agent.memorykb.factory.trace.AgentTraceRepository;
import com.company.bj.agent.memorykb.factory.trace.JdbcAgentTraceRepository;
import java.time.Instant;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

/**
 * 策展主题到信源精确匹配的测试。
 *
 * <p><b>这是阶段三的破坏性变更</b>（design.md D4）：策展不再走
 * 「恰好只有一个权威信源就用它」的退化路径 ——
 * 留着它，「主题映射配错了」这件事就会看起来「好像能跑」。
 */
class CuratorSourceMatchingTest {

    /** 标记仓储。 */
    private KnowledgeFlagRepository flags;

    /** 条目仓储。 */
    private KnowledgeItemRepository items;

    /** 轨迹仓储。 */
    private AgentTraceRepository traces;

    /** 运行记录仓储。 */
    private CuratorRunRepository runs;

    /** 信源服务。 */
    private ProvenanceService provenance;

    /**
     * 每个用例前重建干净的表。
     */
    @BeforeEach
    void setUp() {
        DataSource dataSource = new SimpleDriverDataSource(new org.h2.Driver(),
                "jdbc:h2:mem:matching;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP TABLE IF EXISTS kb_flag");
        jdbc.execute("DROP TABLE IF EXISTS kb_knowledge_item");
        jdbc.execute("DROP TABLE IF EXISTS kb_agent_trace");
        jdbc.execute("DROP TABLE IF EXISTS kb_curator_run");
        jdbc.execute("""
            CREATE TABLE kb_flag (
                id VARCHAR(36) PRIMARY KEY, agent_id VARCHAR(128) NOT NULL,
                domain_id VARCHAR(64) NOT NULL DEFAULT 'default',
                trace_id VARCHAR(36), issue_type VARCHAR(16) NOT NULL,
                description TEXT NOT NULL, suggestion TEXT, status VARCHAR(16) NOT NULL,
                created_at TIMESTAMP NOT NULL)""");
        jdbc.execute("""
            CREATE TABLE kb_knowledge_item (
                id VARCHAR(36) PRIMARY KEY, document_id VARCHAR(128) NOT NULL,
                domain_id VARCHAR(64) NOT NULL DEFAULT 'default',
                type VARCHAR(16) NOT NULL, title VARCHAR(256) NOT NULL, version INT NOT NULL,
                effective_from TIMESTAMP NOT NULL, status VARCHAR(16) NOT NULL,
                source_refs CLOB, updated_at TIMESTAMP NOT NULL)""");
        jdbc.execute("""
            CREATE TABLE kb_agent_trace (
                id VARCHAR(36) PRIMARY KEY, agent_id VARCHAR(128) NOT NULL,
                session_id VARCHAR(128) NOT NULL, input TEXT NOT NULL,
                steps CLOB, output TEXT, created_at TIMESTAMP NOT NULL)""");
        jdbc.execute("""
            CREATE TABLE kb_curator_run (
                id VARCHAR(36) PRIMARY KEY, started_at TIMESTAMP NOT NULL,
                finished_at TIMESTAMP, flags_processed CLOB, knowledge_updated CLOB,
                domain_ids CLOB, status VARCHAR(16), approval_gate_enabled BOOLEAN)""");
        flags = new JdbcKnowledgeFlagRepository(dataSource);
        items = new JdbcKnowledgeItemRepository(dataSource,
                com.company.bj.agent.memorykb.factory.GovernanceJson.newMapper());
        traces = new JdbcAgentTraceRepository(dataSource,
                com.company.bj.agent.memorykb.factory.GovernanceJson.newMapper());
        runs = new JdbcCuratorRunRepository(dataSource,
                com.company.bj.agent.memorykb.factory.GovernanceJson.newMapper());
        provenance = new ProvenanceService();
    }

    /**
     * 构造一条标记。
     *
     * @param id          标记标识
     * @param description 描述（主题）
     * @return 标记
     */
    private KnowledgeFlag flag(String id, String description) {
        return KnowledgeFlag.pending(id, "business-agent", null, IssueType.MISSING,
                description, null, Instant.parse("2026-12-01T00:00:00Z"));
    }

    /**
     * 主题已登记信源时按主题精确匹配。
     */
    @Test
    @DisplayName("主题已登记信源时按主题精确匹配")
    void registeredTopicMatchesItsSource() {
        provenance.registerForTopic("营收口径", "policy-2026", SourceAuthority.AUTHORITATIVE);
        provenance.registerForTopic("退款口径", "policy-2027", SourceAuthority.AUTHORITATIVE);
        flags.save(flag("f1", "营收口径"));

        CuratorService curator = new CuratorService(flags, traces, items, runs, provenance, null);
        curator.curatePending(1);

        // 条目写入成功且引用的是「营收口径」对应的那条信源
        assertThat(items.findAll()).hasSize(1);
        assertThat(items.findAll().get(0).sourceRefs().get(0).sourceId())
                .isEqualTo("policy-2026");
    }

    /**
     * 主题未登记信源时保持待处理 —— 即使登记里恰好只有一个权威信源。
     */
    @Test
    @DisplayName("主题未登记信源时保持待处理不退化")
    void unregisteredTopicStaysPendingWithoutFallback() {
        // 只登记信源本身，不登记主题映射
        provenance.register("policy-2026", SourceAuthority.AUTHORITATIVE);
        flags.save(flag("f1", "营收口径"));

        CuratorService curator = new CuratorService(flags, traces, items, runs, provenance, null);
        curator.curatePending(1);

        assertThat(items.findAll()).isEmpty();
        assertThat(flags.findByStatus(FlagStatus.PENDING)).hasSize(1);
    }

    /**
     * 兼容期开关打开时退化路径恢复。
     */
    @Test
    @DisplayName("兼容期开关打开时退化路径恢复")
    void fallbackIsRestorableBySwitch() {
        provenance.register("policy-2026", SourceAuthority.AUTHORITATIVE);
        flags.save(flag("f1", "营收口径"));

        CuratorService curator = new CuratorService(flags, traces, items, runs, provenance, null);
        curator.attachVersionGovernance(true);
        curator.curatePending(1);

        assertThat(items.findAll()).hasSize(1);
        assertThat(flags.findByStatus(FlagStatus.PENDING)).isEmpty();
    }

    /**
     * 缺信源的标记列表可被列出 —— 部署检查用。
     */
    @Test
    @DisplayName("缺信源的标记可被列出供部署检查")
    void flagsWithoutSourceAreListable() {
        provenance.registerForTopic("营收口径", "policy-2026", SourceAuthority.AUTHORITATIVE);
        flags.save(flag("f1", "营收口径"));
        flags.save(flag("f2", "退款口径"));

        CuratorService curator = new CuratorService(flags, traces, items, runs, provenance, null);
        List<KnowledgeFlag> withoutSource = curator.pendingFlagsWithoutSource();

        assertThat(withoutSource).hasSize(1);
        assertThat(withoutSource.get(0).id()).isEqualTo("f2");
    }
}
