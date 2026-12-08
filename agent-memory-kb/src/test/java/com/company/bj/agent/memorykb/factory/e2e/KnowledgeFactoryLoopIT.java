package com.company.bj.agent.memorykb.factory.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.company.bj.agent.memorykb.factory.curator.CuratorRun;
import com.company.bj.agent.memorykb.factory.curator.CuratorRunRepository;
import com.company.bj.agent.memorykb.factory.curator.CuratorService;
import com.company.bj.agent.memorykb.factory.curator.JdbcCuratorRunRepository;
import com.company.bj.agent.memorykb.factory.curator.KnowledgeContentWriter;
import com.company.bj.agent.memorykb.factory.flag.FlagStatus;
import com.company.bj.agent.memorykb.factory.flag.IssueType;
import com.company.bj.agent.memorykb.factory.flag.JdbcKnowledgeFlagRepository;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlag;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlagRepository;
import com.company.bj.agent.memorykb.factory.flag.ReportKnowledgeGapTool;
import com.company.bj.agent.memorykb.factory.item.ItemStatus;
import com.company.bj.agent.memorykb.factory.item.JdbcKnowledgeItemRepository;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItem;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItemRepository;
import com.company.bj.agent.memorykb.factory.provenance.ProvenanceService;
import com.company.bj.agent.memorykb.factory.provenance.SourceAuthority;
import com.company.bj.agent.memorykb.factory.trace.AgentTrace;
import com.company.bj.agent.memorykb.factory.trace.AgentTraceCollector;
import com.company.bj.agent.memorykb.factory.trace.AgentTraceRepository;
import com.company.bj.agent.memorykb.factory.trace.JdbcAgentTraceRepository;
import com.company.bj.agent.memorykb.factory.trace.TraceStep;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

/**
 * 知识工厂闭环的端到端测试。
 *
 * <p><b>阶段一的验收断言</b>：同一个错误，第二轮能不能不犯。
 *
 * <p>这个断言分四步：
 * <ol>
 *   <li>知识库里没有某口径 → 业务轨检索未命中 → 上报缺口；</li>
 *   <li>输出含「需核实」提示（业务不中断）；</li>
 *   <li>手动策展：依据权威信源把正确口径写入知识库；</li>
 *   <li><b>再次发起同一请求 → 命中新写入的口径 → 不再需要核实</b>。</li>
 * </ol>
 *
 * <p>第 4 步是整个系统的意义所在：知识库不再只增不减，
 * 而是能从真实使用中长出正确内容。
 */
class KnowledgeFactoryLoopIT {

    /** 提问内容 —— 两轮完全相同。 */
    private static final String QUESTION = "营收口径是怎么算的？";

    /** 权威信源给出的正确口径。 */
    private static final String AUTHORITATIVE_CONTENT = "营收按到账口径统计，剔除退款与内部往来。";

    /**
     * 标记的主题 —— 策展按它精确匹配权威信源。
     *
     * <p>阶段三 D4 移除了「恰好只有一个权威信源就用它」的退化路径，
     * 现在策展<b>按标记描述精确匹配</b>信源。主题对不上就找不到信源，
     * 标记保持待处理 —— 这在阶段三是<b>正确行为</b>，但会让断言失败。
     */
    private static final String FLAG_TOPIC = "知识库里没有营收口径的权威定义";

    /** 权威信源标识。 */
    private static final String SOURCE_ID = "finance-policy-2026";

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

    /** 模拟知识库 —— 保存已写入的正文，模拟向量库。 */
    private FakeKnowledgeBase knowledgeBase;

    /**
     * 每个用例前重建干净的表与依赖。
     */
    @BeforeEach
    void setUp() {
        DataSource dataSource = new SimpleDriverDataSource(new org.h2.Driver(),
            "jdbc:h2:mem:loop;DB_CLOSE_DELAY=-1", "sa", "");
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
        knowledgeBase = new FakeKnowledgeBase();
    }

    /**
     * 完整的闭环：缺口被发现 → 策展修复 → 第二轮不再犯。
     *
     * <p>这是阶段一的核心验收断言。
     */
    @Test
    @DisplayName("同一个错误第二轮不再犯")
    void sameErrorIsNotRepeatedInSecondRound() {
        // ---- 第一轮：知识库为空，业务轨检索未命中，上报缺口 ----
        String firstAnswer = runBusinessTurn();

        assertThat(knowledgeBase.search(QUESTION)).isEmpty();
        assertThat(flags.findByStatus(FlagStatus.PENDING)).hasSize(1);
        assertThat(firstAnswer).contains("需核实");

        // ---- 手动策展：依据权威信源写入正确口径 ----
        registerAuthoritativeSource();
        CuratorService curator = new CuratorService(flags, traces, items, runs, provenance,
                knowledgeBase);

        String curationResult = curator.applyCuration(
                flags.findByStatus(FlagStatus.PENDING).get(0).id(),
                "营收口径", AUTHORITATIVE_CONTENT, "finance-policy-2026");

        assertThat(curationResult).contains("已写入知识条目");
        assertThat(flags.findByStatus(FlagStatus.PENDING)).isEmpty();
        assertThat(flags.findByStatus(FlagStatus.RESOLVED)).hasSize(1);
        assertThat(knowledgeBase.search(QUESTION)).hasSize(1);

        // ---- 第二轮：同一请求，命中新写入的口径 ----
        String secondAnswer = runBusinessTurn();

        assertThat(knowledgeBase.search(QUESTION)).hasSize(1);
        assertThat(secondAnswer).contains(AUTHORITATIVE_CONTENT);
        assertThat(secondAnswer).doesNotContain("需核实");
        // 第二轮不该再产生新的缺口标记
        assertThat(flags.findByStatus(FlagStatus.PENDING)).isEmpty();
    }

    /**
     * 写入的知识条目携带版本、生效时间与溯源。
     */
    @Test
    @DisplayName("策展写入的条目携带版本生效时间与溯源")
    void writtenItemCarriesGovernanceMetadata() {
        registerAuthoritativeSource();
        KnowledgeFlag flag = KnowledgeFlag.pending("f1", "business-agent", null,
                IssueType.MISSING, FLAG_TOPIC, null, Instant.now());
        flags.save(flag);

        CuratorService curator = new CuratorService(flags, traces, items, runs, provenance,
                knowledgeBase);
        curator.applyCuration("f1", "营收口径", AUTHORITATIVE_CONTENT, "finance-policy-2026");

        KnowledgeItem item = items.findByStatus(ItemStatus.ACTIVE).get(0);
        assertThat(item.version()).isEqualTo(1);
        assertThat(item.effectiveFrom()).isNotNull();
        assertThat(item.sourceRefs()).hasSize(1);
        assertThat(item.sourceRefs().get(0).sourceId()).isEqualTo("finance-policy-2026");
        assertThat(item.sourceRefs().get(0).authority()).isEqualTo(SourceAuthority.AUTHORITATIVE);
    }

    /**
     * 没有权威信源时，知识库不增长，缺口标记留着等下一轮。
     */
    @Test
    @DisplayName("没有权威信源时知识库不增长且缺口标记保留")
    void withoutAuthoritativeSourceKnowledgeBaseDoesNotGrow() {
        runBusinessTurn();

        CuratorService curator = new CuratorService(flags, traces, items, runs, provenance,
                knowledgeBase);
        curator.curatePending(5);

        assertThat(knowledgeBase.search(QUESTION)).isEmpty();
        assertThat(flags.findByStatus(FlagStatus.PENDING)).hasSize(1);
    }

    /**
     * 策展运行被记录下来，可追溯知识库的变化。
     */
    @Test
    @DisplayName("策展运行被记录下来可追溯知识库变化")
    void curatorRunProvidesAuditability() {
        runBusinessTurn();
        registerAuthoritativeSource();
        CuratorService curator = new CuratorService(flags, traces, items, runs, provenance,
                knowledgeBase);

        CuratorRun run = curator.curatePending(1);

        CuratorRun stored = runs.findById(run.id()).orElseThrow();
        assertThat(stored.flagsProcessed()).hasSize(1);
        assertThat(stored.knowledgeUpdated()).hasSize(1);
        assertThat(stored.status()).isEqualTo(CuratorRun.RunStatus.SUCCESS);
    }

    /**
     * 模拟一次业务轨的问答。
     *
     * <p>流程与真实链路一致：检索知识库 → 未命中则上报缺口 →
     * 输出里带上「需核实」提示（业务不中断）。
     *
     * @return 本轮的最终输出
     */
    private String runBusinessTurn() {
        AgentTraceCollector collector = new AgentTraceCollector(
                "trace-" + Instant.now().toEpochMilli());
        ReportKnowledgeGapTool reportTool = new ReportKnowledgeGapTool("business-agent", flags);

        List<String> hits = knowledgeBase.search(QUESTION);
        collector.recordStep("search_knowledge", "query=" + QUESTION,
                hits.isEmpty() ? "命中 0 条" : "命中 " + hits.size() + " 条");

        StringBuilder answer = new StringBuilder();
        if (hits.isEmpty()) {
            // 检索未命中 → 上报缺口。上报不阻断交付。
            String reportResult = reportTool.reportGap(
                    FLAG_TOPIC, "缺失", null, null);
            collector.recordStep("report_knowledge_gap", "description=缺营收口径", reportResult);
            answer.append("根据现有资料无法确认该口径，")
                  .append("该部分需核实。")
                  .append(reportResult);
        } else {
            answer.append(String.join("\n", hits));
        }

        traces.save(collector.snapshot(collector.currentTraceId(), "business-agent",
                "s1", QUESTION, answer.toString(), Instant.now()));
        return answer.toString();
    }

    /**
     * 登记权威信源，并<b>把它绑定到标记的主题上</b>。
     *
     * <p><b>为什么必须绑主题</b>：
     * 阶段三 D4 移除了「恰好只有一个权威信源就用它」的退化路径 ——
     * 那条分支会让「主题映射配错了」看起来「好像能跑」，
     * 主题匹配就永远得不到真正验证。
     * 现在策展按标记描述（即主题）精确匹配信源，找不到就保持待处理。
     *
     * <p>因此本用例必须走 {@code registerForTopic}：
     * 只登记信源等级而不绑定主题，策展会正确地「什么都不做」——
     * 这正是阶段三想要的行为（配置缺失要立刻暴露，而不是静默兜底）。
     */
    private void registerAuthoritativeSource() {
        provenance.registerForTopic(FLAG_TOPIC, SOURCE_ID, SourceAuthority.AUTHORITATIVE);
    }

    /**
     * 模拟向量库 —— 保存正文并支持按关键词检索。
     *
     * <p>刻意做成最简：端到端测试要验证的是<b>闭环行为</b>，
     * 而非向量库的 IO 与相似度算法。
     */
}
