package com.company.bj.agent.memorykb.factory.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.company.bj.agent.memorykb.factory.approval.ApprovalService;
import com.company.bj.agent.memorykb.factory.approval.CurationApprovalRepository;
import com.company.bj.agent.memorykb.factory.approval.CurationProposal;
import com.company.bj.agent.memorykb.factory.approval.CurationProposalRepository;
import com.company.bj.agent.memorykb.factory.approval.JdbcCurationApprovalRepository;
import com.company.bj.agent.memorykb.factory.approval.JdbcCurationProposalRepository;
import com.company.bj.agent.memorykb.factory.curator.CuratorRun;
import com.company.bj.agent.memorykb.factory.curator.CuratorRunRepository;
import com.company.bj.agent.memorykb.factory.curator.CuratorService;
import com.company.bj.agent.memorykb.factory.curator.JdbcCuratorRunRepository;
import com.company.bj.agent.memorykb.factory.curator.KnowledgeContentWriter;
import com.company.bj.agent.memorykb.factory.curator.KnowledgeWriter;
import com.company.bj.agent.memorykb.factory.domain.KnowledgeDomain;
import com.company.bj.agent.memorykb.factory.flag.FlagStatus;
import com.company.bj.agent.memorykb.factory.flag.IssueType;
import com.company.bj.agent.memorykb.factory.flag.JdbcKnowledgeFlagRepository;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlag;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlagRepository;
import com.company.bj.agent.memorykb.factory.item.ItemStatus;
import com.company.bj.agent.memorykb.factory.item.JdbcKnowledgeItemRepository;
import com.company.bj.agent.memorykb.factory.item.KnowledgeDocumentId;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItem;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItemRepository;
import com.company.bj.agent.memorykb.factory.provenance.ProvenanceService;
import com.company.bj.agent.memorykb.factory.provenance.SourceAuthority;
import com.company.bj.agent.memorykb.factory.trace.AgentTraceRepository;
import com.company.bj.agent.memorykb.factory.trace.JdbcAgentTraceRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

/**
 * 阶段四端到端测试：多业务域接入的隔离性。
 *
 * <p>这是阶段四的核心验收断言 —— <b>两个域各自上报、各自策展、互不污染</b>。
 *
 * <p>隔离性如果只靠单元测试保证，很容易在某一层漏掉：
 * 标记分域了但条目没分、条目分域了但检索没过滤、
 * 方案分域了但审核队列没隔离 —— 任何一处漏掉都会导致跨域污染，
 * 而跨域污染在业务上比「查不到」严重得多：它会让一个域的规范
 * 被当成另一个域的规范执行。
 */
class MultiAgentScaleOutIT {

    /** 数据源。 */
    private DataSource dataSource;

    /** 标记仓储。 */
    private KnowledgeFlagRepository flags;

    /** 条目仓储。 */
    private KnowledgeItemRepository items;

    /** 运行记录仓储。 */
    private CuratorRunRepository runs;

    /** 方案仓储。 */
    private CurationProposalRepository proposals;

    /** 审核服务。 */
    private ApprovalService approvals;

    /** 策展服务。 */
    private CuratorService curator;

    /** 信源服务。 */
    private ProvenanceService provenance;

    /** 模拟知识库。 */
    private FakeKnowledgeBase knowledgeBase;

    /**
     * 每个用例前重建干净的表与依赖。
     */
    @BeforeEach
    void setUp() {
        dataSource = new SimpleDriverDataSource(new org.h2.Driver(),
            "jdbc:h2:mem:scaleout;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP TABLE IF EXISTS kb_curation_plan");
        jdbc.execute("DROP TABLE IF EXISTS kb_curation_approval");
        jdbc.execute("DROP TABLE IF EXISTS kb_flag");
        jdbc.execute("DROP TABLE IF EXISTS kb_knowledge_item");
        jdbc.execute("DROP TABLE IF EXISTS kb_agent_trace");
        jdbc.execute("DROP TABLE IF EXISTS kb_curator_run");
        jdbc.execute("""
            CREATE TABLE kb_curation_plan (
                id VARCHAR(36) PRIMARY KEY, flag_id VARCHAR(36) NOT NULL,
                domain_id VARCHAR(64) NOT NULL DEFAULT 'default',
                title VARCHAR(256) NOT NULL, content TEXT NOT NULL,
                source_id VARCHAR(128), trace_id VARCHAR(36), status VARCHAR(16) NOT NULL,
                submitted_at TIMESTAMP NOT NULL, written_at TIMESTAMP,
                failure_reason VARCHAR(512), related_flag_ids TEXT)""");
        jdbc.execute("""
            CREATE TABLE kb_curation_approval (
                id VARCHAR(36) PRIMARY KEY, plan_id VARCHAR(36) NOT NULL,
                decision VARCHAR(16) NOT NULL, reviewer VARCHAR(128) NOT NULL,
                decided_at TIMESTAMP NOT NULL, reason VARCHAR(512))""");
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
        AgentTraceRepository traces = new JdbcAgentTraceRepository(dataSource, mapper);
        runs = new JdbcCuratorRunRepository(dataSource, mapper);
        proposals = new JdbcCurationProposalRepository(dataSource);
        CurationApprovalRepository approvalsRepo = new JdbcCurationApprovalRepository(dataSource);
        provenance = new ProvenanceService();
        knowledgeBase = new FakeKnowledgeBase();

        KnowledgeWriter writer = new KnowledgeWriter(items, flags, provenance, knowledgeBase);
        approvals = new ApprovalService(proposals, approvalsRepo, flags, writer, true);
        curator = new CuratorService(flags, traces, items, runs, provenance, knowledgeBase);
        curator.attachApprovalService(approvals, true);
    }

    /**
     * 两个域各自上报、各自策展，产出的条目分属各自的域，互不污染。
     */
    @Test
    @DisplayName("两个域各自策展后条目互不污染")
    void twoDomainsCurateIndependently() {
        saveFlag("sales-1", "sales", "销售口径按签约口径统计");
        saveFlag("finance-1", "finance", "财务口径按到账口径统计");

        curator.curatePending(10);

        // 两个域各产出一条待审核方案
        List<CurationProposal> pending = approvals.pendingQueue(10);
        assertThat(pending).hasSize(2);

        // 审核队列按域隔离 —— 每个域只看到自己的方案
        assertThat(approvals.pendingQueue(10, "sales")).hasSize(1);
        assertThat(approvals.pendingQueue(10, "sales").get(0).domainId()).isEqualTo("sales");
        assertThat(approvals.pendingQueue(10, "finance")).hasSize(1);
        assertThat(approvals.pendingQueue(10, "finance").get(0).domainId()).isEqualTo("finance");

        // 全部批准 —— 条目写入各自的域
        for (CurationProposal proposal : pending) {
            approvals.approve(proposal.id(), "审核员甲", "依据充分");
        }

        List<KnowledgeItem> active = items.findByStatus(ItemStatus.ACTIVE);
        assertThat(active).hasSize(2);
        assertThat(items.findByDomain("sales")).hasSize(1);
        assertThat(items.findByDomain("finance")).hasSize(1);
        assertThat(items.findByDomain("sales").get(0).domainId()).isEqualTo("sales");
        assertThat(items.findByDomain("finance").get(0).domainId()).isEqualTo("finance");

        // 缺省域不是公共域 —— 它不该吸收任何域的条目
        assertThat(items.findByDomain(KnowledgeDomain.DEFAULT_DOMAIN_ID)).isEmpty();
    }

    /**
     * 跨域同名主题不合并，也不各自产出 —— 留给人工裁决。
     */
    @Test
    @DisplayName("跨域同名主题不归纳不合并")
    void crossDomainSameTopicIsNotSynthesized() {
        // 同一个主题，两个域各一条标记
        saveFlag("sales-1", "sales", "统一口径按到账口径统计");
        saveFlag("finance-1", "finance", "统一口径按到账口径统计");

        curator.curateSynthesized(10);

        // 跨域同名主题被记为待裁决的冲突，未产出任何条目
        assertThat(items.findByStatus(ItemStatus.ACTIVE)).isEmpty();
        assertThat(items.findByStatus(ItemStatus.DRAFT)).isEmpty();
    }

    /**
     * 同主题跨域产生不同的文档标识 —— 否则两域的知识会互相覆盖。
     */
    @Test
    @DisplayName("同主题跨域产生不同文档标识")
    void sameTopicAcrossDomainsYieldsDifferentDocumentIds() {
        String salesDoc = KnowledgeDocumentId.of("sales", "统一口径");
        String financeDoc = KnowledgeDocumentId.of("finance", "统一口径");

        assertThat(salesDoc).isNotEqualTo(financeDoc);
        // 缺省域下与既有派生结果一致 —— 存量条目的文档标识不变
        assertThat(KnowledgeDocumentId.of(KnowledgeDomain.DEFAULT_DOMAIN_ID, "统一口径"))
                .isEqualTo(KnowledgeDocumentId.of(null, "统一口径"));
    }

    /**
     * 标记按域查询只返回该域的标记。
     */
    @Test
    @DisplayName("标记按域查询只返回该域标记")
    void flagsAreQueryableByDomain() {
        saveFlag("sales-1", "sales", "销售口径按签约口径统计");
        saveFlag("finance-1", "finance", "财务口径按到账口径统计");
        saveFlag("default-1", KnowledgeDomain.DEFAULT_DOMAIN_ID, "缺省口径按历史口径统计");

        assertThat(flags.findByStatusAndDomain(FlagStatus.PENDING, "sales")).hasSize(1);
        assertThat(flags.findByStatusAndDomain(FlagStatus.PENDING, "finance")).hasSize(1);
        assertThat(flags.findByStatusAndDomain(FlagStatus.PENDING,
                KnowledgeDomain.DEFAULT_DOMAIN_ID)).hasSize(1);
        assertThat(flags.findByStatusAndDomain(FlagStatus.PENDING, "unknown")).isEmpty();
    }

    /**
     * 策展运行记录携带本次覆盖的业务域 —— 观测视图据此回答
     * 「这个域最近被策展过吗」。
     */
    @Test
    @DisplayName("策展运行记录携带覆盖的业务域")
    void curatorRunCarriesCoveredDomains() {
        saveFlag("sales-1", "sales", "销售口径按签约口径统计");
        saveFlag("finance-1", "finance", "财务口径按到账口径统计");

        CuratorRun run = curator.curatePending(10);

        assertThat(run.domainIds()).containsExactlyInAnyOrder("sales", "finance");
        List<CuratorRun> stored = runs.findAll();
        assertThat(stored).hasSize(1);
        assertThat(stored.get(0).domainIds()).containsExactlyInAnyOrder("sales", "finance");
    }

    /**
     * 保存一条待处理标记。
     *
     * @param id       标记标识
     * @param domainId 业务域标识
     * @param content  修正建议（同时作为策展主题）
     */
    private void saveFlag(String id, String domainId, String content) {
        flags.save(KnowledgeFlag.pending(id, "business-agent", domainId, null,
                IssueType.MISSING, content, content, Instant.now()));
        provenance.registerForTopic(content, sourceIdOf(domainId), SourceAuthority.AUTHORITATIVE);
    }

    /**
     * 取某域的信源标识 —— 各域用不同的信源，避免信源映射串域。
     *
     * @param domainId 业务域标识
     * @return 信源标识
     */
    private String sourceIdOf(String domainId) {
        return domainId + "-policy-2026";
    }

    /**
     * 模拟知识库 —— 按文档标识存放内容。
     */
    private static class FakeKnowledgeBase implements KnowledgeContentWriter {

        /** 已写入的内容。 */
        private final Map<String, String> contents = new ConcurrentHashMap<>();

        @Override
        public void write(String documentId, String title, String content) {
            contents.put(documentId, title + "\n\n" + content);
        }

        /**
         * 按关键词查找命中。
         *
         * @param keyword 关键词
         * @return 命中的内容列表
         */
        List<String> search(String keyword) {
            return contents.values().stream()
                    .filter(value -> value.contains(keyword))
                    .toList();
        }
    }
}
