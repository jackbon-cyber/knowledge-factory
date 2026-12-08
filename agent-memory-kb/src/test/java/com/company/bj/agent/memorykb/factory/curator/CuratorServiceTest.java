package com.company.bj.agent.memorykb.factory.curator;

import static org.assertj.core.api.Assertions.assertThat;

import com.company.bj.agent.memorykb.factory.flag.FlagStatus;
import com.company.bj.agent.memorykb.factory.flag.IssueType;
import com.company.bj.agent.memorykb.factory.flag.JdbcKnowledgeFlagRepository;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlag;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlagRepository;
import com.company.bj.agent.memorykb.factory.item.ItemStatus;
import com.company.bj.agent.memorykb.factory.item.JdbcKnowledgeItemRepository;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItem;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItemRepository;
import com.company.bj.agent.memorykb.factory.provenance.ProvenanceService;
import com.company.bj.agent.memorykb.factory.provenance.SourceAuthority;
import com.company.bj.agent.memorykb.factory.trace.AgentTrace;
import com.company.bj.agent.memorykb.factory.trace.AgentTraceRepository;
import com.company.bj.agent.memorykb.factory.trace.JdbcAgentTraceRepository;
import com.company.bj.agent.memorykb.factory.trace.TraceStep;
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
 * 策展服务测试。
 *
 * <p>重点验证两条纪律：
 * <ol>
 *   <li>没有权威信源就<b>不改</b>知识库，标记保持待处理；</li>
 *   <li>写入后标记被回写为已解决，且条目带上版本、生效时间与溯源。</li>
 * </ol>
 */
class CuratorServiceTest {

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
            "jdbc:h2:mem:curator;DB_CLOSE_DELAY=-1", "sa", "");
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
                session_id VARCHAR(128) NOT NULL, input TEXT NOT NULL, steps CLOB,
                output TEXT, created_at TIMESTAMP NOT NULL)""");
        jdbc.execute("""
            CREATE TABLE kb_curator_run (
                id VARCHAR(36) PRIMARY KEY, started_at TIMESTAMP NOT NULL,
                finished_at TIMESTAMP, flags_processed CLOB, knowledge_updated CLOB,
                domain_ids CLOB, status VARCHAR(16), approval_gate_enabled BOOLEAN)""");

        ObjectMapper mapper = new ObjectMapper();
        flags = new JdbcKnowledgeFlagRepository(dataSource);
        items = new JdbcKnowledgeItemRepository(dataSource, mapper);
        traces = new JdbcAgentTraceRepository(dataSource, mapper);
        runs = new JdbcCuratorRunRepository(dataSource, mapper);
        provenance = new ProvenanceService();
    }

    /**
     * 没有权威信源时，策展不修改知识库，标记保持待处理。
     *
     * <p>这是整套设计里最重要的一条失败路径 ——
     * 「先改了再说」正是错误自我强化的起点。
     */
    @Test
    @DisplayName("没有权威信源时不修改知识库且标记保持待处理")
    void withoutAuthoritativeSourceNothingIsWritten() {
        flags.save(pendingFlag("f1", "营收口径的权威定义是什么"));

        CuratorService curator = new CuratorService(flags, traces, items, runs, provenance, null);
        CuratorRun run = curator.curatePending(1);

        assertThat(items.findByStatus(ItemStatus.DRAFT)).isEmpty();
        assertThat(items.findByStatus(ItemStatus.ACTIVE)).isEmpty();
        assertThat(flags.findById("f1").orElseThrow().status()).isEqualTo(FlagStatus.PENDING);
        assertThat(run.status()).isEqualTo(CuratorRun.RunStatus.PARTIAL);
    }

    /**
     * 信源非权威时同样不写 —— 保守默认，宁可少写。
     */
    @Test
    @DisplayName("信源非权威时不修改知识库")
    void nonAuthoritativeSourceIsRejected() {
        provenance.registerForTopic("营收口径的权威定义是什么", "wiki-page",
                SourceAuthority.NON_AUTHORITATIVE);
        flags.save(pendingFlag("f1", "营收口径的权威定义是什么"));

        CuratorService curator = new CuratorService(flags, traces, items, runs, provenance, null);
        curator.curatePending(1);

        assertThat(items.findByStatus(ItemStatus.DRAFT)).isEmpty();
        assertThat(flags.findById("f1").orElseThrow().status()).isEqualTo(FlagStatus.PENDING);
    }

    /**
     * 有权威信源且显式应用策展时，知识条目被写入且带溯源，标记被回写为已解决。
     */
    @Test
    @DisplayName("应用策展后写入条目并回写标记状态")
    void applyCurationWritesItemAndResolvesFlag() {
        provenance.register("policy-2026", SourceAuthority.AUTHORITATIVE);
        flags.save(pendingFlag("f1", "营收口径的权威定义是什么"));

        CuratorService curator = new CuratorService(flags, traces, items, runs, provenance, null);
        String result = curator.applyCuration("f1", "营收口径",
                "营收按到账口径统计", "policy-2026");

        assertThat(result).contains("已写入知识条目");
        assertThat(flags.findById("f1").orElseThrow().status()).isEqualTo(FlagStatus.RESOLVED);

        // 闸门关闭时条目直接生效 —— 没有「批准」动作，但条目不该永远停在草稿。
        List<KnowledgeItem> written = items.findByStatus(ItemStatus.ACTIVE);
        assertThat(written).hasSize(1);
        assertThat(items.findByStatus(ItemStatus.DRAFT)).isEmpty();
        KnowledgeItem item = written.get(0);
        assertThat(item.title()).isEqualTo("营收口径");
        assertThat(item.version()).isEqualTo(1);
        assertThat(item.effectiveFrom()).isNotNull();
        assertThat(item.sourceRefs()).hasSize(1);
        assertThat(item.sourceRefs().get(0).sourceId()).isEqualTo("policy-2026");
    }

    /**
     * 用非权威信源调用写入入口时被拒绝，标记保持待处理。
     */
    @Test
    @DisplayName("用非权威信源调用写入入口时被拒绝")
    void applyCurationRejectsUnauthoritativeSource() {
        flags.save(pendingFlag("f1", "营收口径的权威定义是什么"));

        CuratorService curator = new CuratorService(flags, traces, items, runs, provenance, null);
        String result = curator.applyCuration("f1", "营收口径", "编造的内容", "unknown-source");

        assertThat(result).contains("保持待处理");
        assertThat(items.findByStatus(ItemStatus.DRAFT)).isEmpty();
        assertThat(flags.findById("f1").orElseThrow().status()).isEqualTo(FlagStatus.PENDING);
    }

    /**
     * 一次策展运行只处理一条标记 —— 阶段一的单条处理约定。
     *
     * <p><b>阶段三的破坏性变更</b>：策展不再走「恰好只有一个权威信源就用它」
     * 的退化路径（见 design.md D4），必须按主题精确匹配信源。
     * 本用例的三个标记主题各不相同，因此每个主题都要单独登记信源。
     */
    @Test
    @DisplayName("一次策展运行只处理一条标记")
    void singleRunProcessesOneFlag() {
        provenance.registerForTopic("话题一", "policy-2026", SourceAuthority.AUTHORITATIVE);
        flags.save(pendingFlag("f1", "话题一"));
        flags.save(pendingFlag("f2", "话题二"));
        flags.save(pendingFlag("f3", "话题三"));

        CuratorService curator = new CuratorService(flags, traces, items, runs, provenance, null);
        CuratorRun run = curator.curatePending(1);

        assertThat(run.flagsProcessed()).hasSize(1);
        // 只处理了一条：另两条仍在待处理队列里
        assertThat(flags.findByStatus(FlagStatus.PENDING)).hasSize(2);
    }

    /**
     * 被跳过的标记保持待处理 —— 缺权威信源时宁可不改。
     *
     * <p>这一条比「处理了多少条」更重要：跳过的标记必须留在队列里，
     * 等信源就位后还能被重新处理，而不是被悄悄吃掉。
     */
    @Test
    @DisplayName("被跳过的标记保持待处理不会消失")
    void skippedFlagStaysPending() {
        flags.save(pendingFlag("f1", "话题一"));
        flags.save(pendingFlag("f2", "话题二"));

        CuratorService curator = new CuratorService(flags, traces, items, runs, provenance, null);
        curator.curatePending(5);

        assertThat(flags.findByStatus(FlagStatus.PENDING)).hasSize(2);
        assertThat(flags.findByStatus(FlagStatus.RESOLVED)).isEmpty();
    }

    /**
     * 策展运行记录被落库，可看出处理了哪些标记。
     */
    @Test
    @DisplayName("策展运行记录被落库可看出处理了哪些标记")
    void curatorRunIsRecorded() {
        flags.save(pendingFlag("f1", "话题一"));
        flags.save(pendingFlag("f2", "话题二"));

        CuratorService curator = new CuratorService(flags, traces, items, runs, provenance, null);
        CuratorRun run = curator.curatePending(2);

        CuratorRun stored = runs.findById(run.id()).orElseThrow();
        assertThat(stored.flagsProcessed()).containsExactly("f1", "f2");
        assertThat(stored.status()).isEqualTo(CuratorRun.RunStatus.PARTIAL);
        assertThat(stored.finishedAt()).isNotNull();
    }

    /**
     * 轨迹洞察能读出实际调用序列 —— 策展要靠它理解「大家实际怎么用」。
     */
    @Test
    @DisplayName("轨迹洞察能读出实际调用序列")
    void traceInsightExposesCallSequence() {
        traces.save(AgentTrace.of("tr1", "business-agent", "s1", "营收是多少",
                List.of(new TraceStep("search_knowledge", "q=营收", "命中 0 条")),
                "需要核实", Instant.now()));
        KnowledgeFlag flag = KnowledgeFlag.pending("f1", "business-agent", "tr1",
                IssueType.MISSING, "营收口径的权威定义是什么", null, Instant.now());
        flags.save(flag);

        CuratorService curator = new CuratorService(flags, traces, items, runs, provenance, null);
        List<String> insights = curator.traceInsightsFor("f1");

        assertThat(insights).isNotEmpty();
        assertThat(String.join("\n", insights)).contains("search_knowledge");
    }

    /**
     * 无关联轨迹时洞察为空 —— 轨迹缺失只是少一层信息，不阻断策展。
     */
    @Test
    @DisplayName("无关联轨迹时洞察为空")
    void noTraceYieldsEmptyInsight() {
        flags.save(pendingFlag("f1", "话题一"));

        CuratorService curator = new CuratorService(flags, traces, items, runs, provenance, null);

        assertThat(curator.traceInsightsFor("f1")).isEmpty();
    }

    /**
     * 构造一条待处理标记。
     *
     * @param id          标识
     * @param description 问题描述
     * @return 标记
     */
    private KnowledgeFlag pendingFlag(String id, String description) {
        return KnowledgeFlag.pending(id, "business-agent", null, IssueType.MISSING,
                description, "建议补充正确口径", Instant.now());
    }
}
