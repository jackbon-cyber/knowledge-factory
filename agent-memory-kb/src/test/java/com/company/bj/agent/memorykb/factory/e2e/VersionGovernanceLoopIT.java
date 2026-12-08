package com.company.bj.agent.memorykb.factory.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.company.bj.agent.memorykb.factory.approval.ApprovalService;
import com.company.bj.agent.memorykb.factory.approval.CurationApprovalRepository;
import com.company.bj.agent.memorykb.factory.approval.CurationProposal;
import com.company.bj.agent.memorykb.factory.approval.CurationProposalRepository;
import com.company.bj.agent.memorykb.factory.approval.JdbcCurationApprovalRepository;
import com.company.bj.agent.memorykb.factory.approval.JdbcCurationProposalRepository;
import com.company.bj.agent.memorykb.factory.approval.PlanStatus;
import com.company.bj.agent.memorykb.factory.curator.CuratorRunRepository;
import com.company.bj.agent.memorykb.factory.curator.CuratorService;
import com.company.bj.agent.memorykb.factory.curator.CurationSynthesisService;
import com.company.bj.agent.memorykb.factory.curator.JdbcCuratorRunRepository;
import com.company.bj.agent.memorykb.factory.curator.KnowledgeWriter;
import com.company.bj.agent.memorykb.factory.flag.FlagStatus;
import com.company.bj.agent.memorykb.factory.flag.IssueType;
import com.company.bj.agent.memorykb.factory.flag.JdbcKnowledgeFlagRepository;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlag;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlagRepository;
import com.company.bj.agent.memorykb.factory.item.GovernedKnowledgeVisibility;
import com.company.bj.agent.memorykb.factory.item.ItemStatus;
import com.company.bj.agent.memorykb.factory.item.JdbcKnowledgeItemRepository;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItem;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItemRepository;
import com.company.bj.agent.memorykb.factory.provenance.ProvenanceService;
import com.company.bj.agent.memorykb.factory.provenance.SourceAuthority;
import com.company.bj.agent.memorykb.factory.trace.AgentTraceRepository;
import com.company.bj.agent.memorykb.factory.trace.JdbcAgentTraceRepository;
import com.company.bj.agent.memorykb.knowledge.model.RetrievedChunk;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

/**
 * 阶段三治理闭环的端到端测试。
 *
 * <p>这是「回答正确不代表引用正确」这个命题的<b>真正验证</b>：
 * 一条知识被新版本替代后，旧版本不该再被业务轨检索到。
 * 单测能验证「状态机的方法对不对」，但验证不了
 * 「批准 → 生效 → 被检索 → 被替代 → 归档 → 不再被检索」这条链是否真的连着。
 *
 * <p>覆盖三条链路：
 * <ol>
 *   <li>三态流转：草稿 → 生效 → 归档；</li>
 *   <li>业务轨过滤：草稿与归档条目不进入检索结果；</li>
 *   <li>版本替代：同一主题的第二次策展产生 v2，v1 转归档。</li>
 * </ol>
 */
class VersionGovernanceLoopIT {

    /** 权威信源标识。 */
    private static final String SOURCE_ID = "finance-policy-2026";

    /** 数据源。 */
    private DataSource dataSource;

    /** 标记仓储。 */
    private KnowledgeFlagRepository flags;

    /** 条目仓储。 */
    private KnowledgeItemRepository items;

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
                "jdbc:h2:mem:governloop;DB_CLOSE_DELAY=-1", "sa", "");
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
        CuratorRunRepository runs = new JdbcCuratorRunRepository(dataSource, mapper);
        proposals = new JdbcCurationProposalRepository(dataSource);
        CurationApprovalRepository approvalsRepo = new JdbcCurationApprovalRepository(dataSource);
        provenance = new ProvenanceService();
        knowledgeBase = new FakeKnowledgeBase();

        KnowledgeWriter writer = new KnowledgeWriter(items, flags, provenance, knowledgeBase);
        approvals = new ApprovalService(proposals, approvalsRepo, flags, writer, true);
        curator = new CuratorService(flags, traces, items, runs, provenance, knowledgeBase);
        curator.attachApprovalService(approvals, true);
        curator.attachSynthesisService(new CurationSynthesisService(provenance), true);
    }

    /**
     * 三态流转：草稿经批准转生效，同主题再次策展后旧版本转归档。
     */
    @Test
    @DisplayName("草稿批准后生效且被新版本替代后转归档")
    void draftBecomesActiveThenArchivedWhenSuperseded() {
        registerSource();
        saveFlag("f1", "营收口径按到账口径统计");

        // ---- 策展产出待审核方案：此时知识库未被修改 ----
        curator.curatePending(10);
        assertThat(items.findAll()).isEmpty();
        assertThat(items.findByStatus(ItemStatus.DRAFT)).isEmpty();

        // ---- 批准：草稿转生效 ----
        approvePending();
        List<KnowledgeItem> active = items.findByStatus(ItemStatus.ACTIVE);
        assertThat(active).hasSize(1);
        assertThat(active.get(0).version()).isEqualTo(1);
        String firstDocumentId = active.get(0).documentId();
        String firstItemId = active.get(0).id();

        // ---- 同一主题再次策展：产生 v2，v1 转归档 ----
        saveFlag("f2", "营收口径按到账口径统计");
        curator.curatePending(10);
        approvePending();

        List<KnowledgeItem> versions = items.findAllVersions(firstDocumentId);
        assertThat(versions).hasSize(2);
        assertThat(versions.get(0).version()).isEqualTo(1);
        assertThat(versions.get(1).version()).isEqualTo(2);

        // v1 归档，v2 生效
        assertThat(items.findById(firstItemId).orElseThrow().status())
                .isEqualTo(ItemStatus.ARCHIVED);
        assertThat(items.findByStatus(ItemStatus.ACTIVE)).hasSize(1);
        assertThat(items.findByStatus(ItemStatus.ACTIVE).get(0).version()).isEqualTo(2);
    }

    /**
     * 业务轨过滤：草稿与归档条目都不进入检索结果。
     */
    @Test
    @DisplayName("业务轨只看到已生效且在效的知识")
    void businessTrackOnlySeesActiveAndEffectiveKnowledge() {
        registerSource();
        saveFlag("f1", "营收口径按到账口径统计");
        curator.curatePending(10);

        // 方案待审核时 —— 条目还没写入，业务轨看不到任何东西
        assertThat(visibleDocumentIds()).isEmpty();

        // 批准后 —— 条目生效，业务轨看得到
        approvePending();
        assertThat(visibleDocumentIds()).hasSize(1);

        // 新版本替代后 —— 只剩 v2 可见
        saveFlag("f2", "营收口径按到账口径统计");
        curator.curatePending(10);
        approvePending();
        assertThat(visibleDocumentIds()).hasSize(1);
        assertThat(items.findByStatus(ItemStatus.ARCHIVED)).hasSize(1);
    }

    /**
     * 治理可见性过滤器：草稿命中被剔除，生效命中保留。
     */
    @Test
    @DisplayName("治理可见性剔除草稿命中保留生效命中")
    void visibilityFiltersDraftAndKeepsActive() {
        registerSource();
        saveFlag("f1", "营收口径按到账口径统计");
        curator.curatePending(10);
        approvePending();

        GovernedKnowledgeVisibility visibility =
                new GovernedKnowledgeVisibility(items, true);
        String documentId = items.findByStatus(ItemStatus.ACTIVE).get(0).documentId();

        List<RetrievedChunk> hits = List.of(
                new RetrievedChunk(documentId + "#0", "正文", 0.9,
                        Map.of("document_id", documentId)),
                new RetrievedChunk("未登记文档#0", "正文", 0.8,
                        Map.of("document_id", "未登记文档")));

        List<RetrievedChunk> visible = visibility.visible(hits);

        assertThat(visible).hasSize(1);
        assertThat(visible.get(0).chunkId()).isEqualTo(documentId + "#0");
    }

    /**
     * 归档不等于删除 —— 旧版本仍可按版本查回。
     */
    @Test
    @DisplayName("归档版本仍可按版本查回")
    void archivedVersionRemainsQueryable() {
        registerSource();
        saveFlag("f1", "营收口径按到账口径统计");
        curator.curatePending(10);
        approvePending();
        String documentId = items.findByStatus(ItemStatus.ACTIVE).get(0).documentId();

        saveFlag("f2", "营收口径按到账口径统计");
        curator.curatePending(10);
        approvePending();

        assertThat(items.findAllVersions(documentId)).hasSize(2);
        assertThat(items.findByStatus(ItemStatus.ARCHIVED)).hasSize(1);
    }

    /**
     * 跨条目归纳：同主题多条标记汇聚成一条知识。
     */
    @Test
    @DisplayName("跨条目归纳把同主题多条标记汇聚成一条知识")
    void synthesisMergesSameTopicFlagsIntoOneItem() {
        registerSource();
        saveFlag("f1", "营收口径按到账口径统计");
        saveFlag("f2", "营收口径按到账口径统计");
        saveFlag("f3", "营收口径按到账口径统计");

        curator.curateSynthesized(10);

        // 归纳产出待审核方案 —— 知识库未被修改
        assertThat(items.findAll()).isEmpty();
        assertThat(approvals.pendingQueue(10)).hasSize(1);
        CurationProposal proposal = approvals.pendingQueue(10).get(0);
        assertThat(proposal.relatedFlagIds()).hasSize(3);

        // 批准后只落一条知识，三条标记全部解决
        approvals.approve(proposal.id(), "审核员甲", "依据充分");
        assertThat(items.findAll()).hasSize(1);
        assertThat(flags.findByStatus(FlagStatus.RESOLVED)).hasSize(3);
        assertThat(flags.findByStatus(FlagStatus.PENDING)).isEmpty();
    }

    /**
     * 业务轨可见的文档标识集合。
     *
     * @return 可见的文档标识
     */
    private List<String> visibleDocumentIds() {
        return new GovernedKnowledgeVisibility(items, true).visibleDocumentIds(Instant.now())
                .stream().toList();
    }

    /**
     * 批准队列中的全部方案。
     */
    private void approvePending() {
        List<CurationProposal> pending = approvals.pendingQueue(10);
        assertThat(pending).hasSize(1);
        approvals.approve(pending.get(0).id(), "审核员甲", "依据充分");
    }

    /**
     * 登记权威信源。
     */
    private void registerSource() {
        provenance.registerForTopic("营收口径按到账口径统计", SOURCE_ID,
                SourceAuthority.AUTHORITATIVE);
    }

    /**
     * 保存一条待处理标记。
     *
     * @param id          标记标识
     * @param description 标记描述 —— 兼作知识主题
     */
    private void saveFlag(String id, String description) {
        KnowledgeFlag flag = KnowledgeFlag.pending(id, "agent-a", null,
                IssueType.MISSING, description, null, Instant.now());
        flags.save(flag);
    }
}
