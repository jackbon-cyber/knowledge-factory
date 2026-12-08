package com.company.bj.agent.memorykb.factory.approval;

import static org.assertj.core.api.Assertions.assertThat;

import com.company.bj.agent.memorykb.factory.curator.CuratorRunRepository;
import com.company.bj.agent.memorykb.factory.curator.CuratorService;
import com.company.bj.agent.memorykb.factory.curator.JdbcCuratorRunRepository;
import com.company.bj.agent.memorykb.factory.curator.KnowledgeContentWriter;
import com.company.bj.agent.memorykb.factory.curator.KnowledgeWriter;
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
import com.company.bj.agent.memorykb.factory.trace.AgentTraceRepository;
import com.company.bj.agent.memorykb.factory.trace.JdbcAgentTraceRepository;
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
 * 审核闸门测试。
 *
 * <p>重点验证三条纪律：
 * <ol>
 *   <li>待审核时知识库<b>未被修改</b>；</li>
 *   <li>批准才写入，且写入携带治理元数据；</li>
 *   <li>驳回不写库，且方案内容保留可再提交。</li>
 * </ol>
 */
class ApprovalServiceTest {

    /** 方案仓储。 */
    private CurationProposalRepository proposals;

    /** 审核记录仓储。 */
    private CurationApprovalRepository approvals;

    /** 标记仓储。 */
    private KnowledgeFlagRepository flags;

    /** 条目仓储。 */
    private KnowledgeItemRepository items;

    /** 信源服务。 */
    private ProvenanceService provenance;

    /** 轨迹仓储。 */
    private AgentTraceRepository traces;

    /** 运行记录仓储。 */
    private CuratorRunRepository runs;

    /** 模拟知识库。 */
    private FakeContentWriter contentWriter;

    /**
     * 每个用例前重建干净的表与依赖。
     */
    @BeforeEach
    void setUp() {
        DataSource dataSource = new SimpleDriverDataSource(new org.h2.Driver(),
            "jdbc:h2:mem:approvalsvc;DB_CLOSE_DELAY=-1", "sa", "");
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
                domain_ids CLOB, status VARCHAR(16))""");

        ObjectMapper mapper = new ObjectMapper();
        proposals = new JdbcCurationProposalRepository(dataSource);
        approvals = new JdbcCurationApprovalRepository(dataSource);
        flags = new JdbcKnowledgeFlagRepository(dataSource);
        items = new JdbcKnowledgeItemRepository(dataSource, mapper);
        AgentTraceRepository traceRepository = new JdbcAgentTraceRepository(dataSource, mapper);
        CuratorRunRepository runRepository = new JdbcCuratorRunRepository(dataSource, mapper);
        traces = traceRepository;
        runs = runRepository;
        provenance = new ProvenanceService();
        contentWriter = new FakeContentWriter();
    }

    /**
     * 构造审核服务。
     *
     * @param gateEnabled 闸门是否开启
     * @return 审核服务
     */
    private ApprovalService service(boolean gateEnabled) {
        KnowledgeWriter writer = new KnowledgeWriter(items, flags, provenance, contentWriter);
        return new ApprovalService(proposals, approvals, flags, writer, gateEnabled);
    }

    /**
     * 提交方案后知识库未被修改，方案处于待审核。
     */
    @Test
    @DisplayName("提交方案后知识库未被修改且方案待审核")
    void submitDoesNotWriteKnowledge() {
        provenance.register("policy-2026", SourceAuthority.AUTHORITATIVE);
        saveFlag("f1");

        String result = service(true).submit("f1", "营收口径", "营收按到账口径统计",
                "policy-2026", "trace-1");

        assertThat(result).contains("已提交待审核");
        assertThat(items.findByStatus(ItemStatus.DRAFT)).isEmpty();
        assertThat(contentWriter.size()).isZero();
        assertThat(proposals.findByStatus(PlanStatus.PENDING_REVIEW, 10)).hasSize(1);
    }

    /**
     * 待审核时标记仍为待处理 —— 方案未终结，问题就还没解决。
     */
    @Test
    @DisplayName("待审核时标记仍为待处理")
    void flagStaysPendingWhileProposalAwaitingReview() {
        provenance.register("policy-2026", SourceAuthority.AUTHORITATIVE);
        saveFlag("f1");
        service(true).submit("f1", "营收口径", "营收按到账口径统计", "policy-2026", null);

        assertThat(flags.findById("f1").orElseThrow().status()).isEqualTo(FlagStatus.PENDING);
    }

    /**
     * 批准后写入知识库，条目携带治理元数据，标记置为已解决。
     */
    @Test
    @DisplayName("批准后写入知识库且标记置为已解决")
    void approveWritesKnowledgeAndResolvesFlag() {
        provenance.register("policy-2026", SourceAuthority.AUTHORITATIVE);
        saveFlag("f1");
        ApprovalService service = service(true);
        service.submit("f1", "营收口径", "营收按到账口径统计", "policy-2026", null);
        String proposalId = proposals.findByStatus(PlanStatus.PENDING_REVIEW, 10).get(0).id();

        String result = service.approve(proposalId, "审核员甲", "依据充分");

        assertThat(result).contains("已批准");
        // 批准 = 确认可用 —— 条目在这一刻从草稿转为生效（阶段三 design.md D11），
        // 从此才参与业务轨的检索。
        List<KnowledgeItem> written = items.findByStatus(ItemStatus.ACTIVE);
        assertThat(written).hasSize(1);
        assertThat(items.findByStatus(ItemStatus.DRAFT)).isEmpty();
        KnowledgeItem item = written.get(0);
        assertThat(item.version()).isEqualTo(1);
        assertThat(item.effectiveFrom()).isNotNull();
        assertThat(item.sourceRefs()).hasSize(1);
        assertThat(item.sourceRefs().get(0).sourceId()).isEqualTo("policy-2026");
        assertThat(flags.findById("f1").orElseThrow().status()).isEqualTo(FlagStatus.RESOLVED);
        assertThat(proposals.findById(proposalId).orElseThrow().status())
                .isEqualTo(PlanStatus.WRITTEN);
    }

    /**
     * 审核动作留痕：审核者、结论、理由、时间。
     */
    @Test
    @DisplayName("审核动作留痕含审核者结论理由与时间")
    void approvalActionIsRecorded() {
        provenance.register("policy-2026", SourceAuthority.AUTHORITATIVE);
        saveFlag("f1");
        ApprovalService service = service(true);
        service.submit("f1", "营收口径", "营收按到账口径统计", "policy-2026", null);
        String proposalId = proposals.findByStatus(PlanStatus.PENDING_REVIEW, 10).get(0).id();

        service.approve(proposalId, "审核员甲", "依据充分");

        List<CurationApproval> history = service.approvalHistory(proposalId);
        assertThat(history).hasSize(1);
        assertThat(history.get(0).decision()).isEqualTo(ApprovalDecision.APPROVED);
        assertThat(history.get(0).reviewer()).isEqualTo("审核员甲");
        assertThat(history.get(0).reason()).isEqualTo("依据充分");
        assertThat(history.get(0).decidedAt()).isNotNull();
    }

    /**
     * 驳回后知识库未被修改，标记仍待处理。
     */
    @Test
    @DisplayName("驳回后知识库未被修改且标记仍待处理")
    void rejectDoesNotWriteKnowledge() {
        provenance.register("policy-2026", SourceAuthority.AUTHORITATIVE);
        saveFlag("f1");
        ApprovalService service = service(true);
        service.submit("f1", "营收口径", "营收按到账口径统计", "policy-2026", null);
        String proposalId = proposals.findByStatus(PlanStatus.PENDING_REVIEW, 10).get(0).id();

        String result = service.reject(proposalId, "审核员甲", "依据不足");

        assertThat(result).contains("已驳回");
        assertThat(items.findByStatus(ItemStatus.DRAFT)).isEmpty();
        assertThat(contentWriter.size()).isZero();
        assertThat(flags.findById("f1").orElseThrow().status()).isEqualTo(FlagStatus.PENDING);
    }

    /**
     * 驳回后方案内容保留，可修正后再次提交。
     */
    @Test
    @DisplayName("驳回后方案内容保留可再次提交")
    void rejectedProposalKeepsContentAndCanResubmit() {
        provenance.register("policy-2026", SourceAuthority.AUTHORITATIVE);
        saveFlag("f1");
        ApprovalService service = service(true);
        service.submit("f1", "营收口径", "营收按到账口径统计", "policy-2026", "trace-1");
        String proposalId = proposals.findByStatus(PlanStatus.PENDING_REVIEW, 10).get(0).id();
        service.reject(proposalId, "审核员甲", "依据不足");

        CurationProposal rejected = proposals.findById(proposalId).orElseThrow();
        assertThat(rejected.content()).isEqualTo("营收按到账口径统计");
        assertThat(rejected.sourceId()).isEqualTo("policy-2026");
        assertThat(rejected.traceId()).isEqualTo("trace-1");

        String resubmitResult = service.resubmit(proposalId);

        assertThat(resubmitResult).contains("已重新提交待审核");
        assertThat(proposals.findById(proposalId).orElseThrow().status())
                .isEqualTo(PlanStatus.PENDING_REVIEW);
        // 审核历史仍在
        assertThat(service.approvalHistory(proposalId)).hasSize(1);
    }

    /**
     * 同一标记不重复排队 —— 否则每次调度都再造一个方案，审核队列被淹没。
     */
    @Test
    @DisplayName("同一标记不重复排队")
    void sameFlagIsNotQueuedTwice() {
        provenance.register("policy-2026", SourceAuthority.AUTHORITATIVE);
        saveFlag("f1");
        ApprovalService service = service(true);
        service.submit("f1", "营收口径", "营收按到账口径统计", "policy-2026", null);

        String second = service.submit("f1", "营收口径", "另一个版本", "policy-2026", null);

        assertThat(second).contains("不重复排队");
        assertThat(proposals.findByStatus(PlanStatus.PENDING_REVIEW, 10)).hasSize(1);
    }

    /**
     * 闸门关闭时直接写入 —— 但运行记录要能看出闸门状态。
     */
    @Test
    @DisplayName("闸门关闭时直接写入知识库")
    void gateDisabledWritesDirectly() {
        provenance.register("policy-2026", SourceAuthority.AUTHORITATIVE);
        saveFlag("f1");

        String result = service(false).submit("f1", "营收口径", "营收按到账口径统计",
                "policy-2026", null);

        assertThat(result).contains("审核闸门处于关闭状态");
        // 闸门关闭时没有「批准」动作，条目同样须生效 ——
        // 否则「写但不审」会退化成「写完但业务轨看不见」。
        assertThat(items.findByStatus(ItemStatus.ACTIVE)).hasSize(1);
        assertThat(flags.findById("f1").orElseThrow().status()).isEqualTo(FlagStatus.RESOLVED);
    }

    /**
     * 审核不存在的方案被拒绝。
     */
    @Test
    @DisplayName("审核不存在的方案被拒绝")
    void approvingUnknownProposalRejected() {
        String result = service(true).approve("p-none", "审核员甲", null);

        assertThat(result).contains("方案不存在");
    }

    /**
     * 审核者为空被拒绝。
     */
    @Test
    @DisplayName("审核者为空被拒绝")
    void blankReviewerRejected() {
        provenance.register("policy-2026", SourceAuthority.AUTHORITATIVE);
        saveFlag("f1");
        ApprovalService service = service(true);
        service.submit("f1", "营收口径", "营收按到账口径统计", "policy-2026", null);
        String proposalId = proposals.findByStatus(PlanStatus.PENDING_REVIEW, 10).get(0).id();

        String result = service.approve(proposalId, "  ", null);

        assertThat(result).contains("审核者不能为空");
        assertThat(items.findByStatus(ItemStatus.DRAFT)).isEmpty();
    }

    /**
     * 非待审核状态的方案不能被重复审核。
     */
    @Test
    @DisplayName("非待审核状态的方案不能被重复审核")
    void nonPendingProposalCannotBeApprovedAgain() {
        provenance.register("policy-2026", SourceAuthority.AUTHORITATIVE);
        saveFlag("f1");
        ApprovalService service = service(true);
        service.submit("f1", "营收口径", "营收按到账口径统计", "policy-2026", null);
        String proposalId = proposals.findByStatus(PlanStatus.PENDING_REVIEW, 10).get(0).id();
        service.approve(proposalId, "审核员甲", "依据充分");

        String result = service.approve(proposalId, "审核员乙", "再批一次");

        assertThat(result).contains("不在待审核状态");
        assertThat(items.findByStatus(ItemStatus.ACTIVE)).hasSize(1);
    }

    /**
     * 写入失败时方案停在写入失败状态且不丢，可重试。
     *
     * <p>注意治理条目<b>已经写入</b> —— 写入顺序固定为「先关系库后向量库」
     * （阶段一 D2）。向量写失败时治理元数据已落库，
     * 但条目状态仍是<b>草稿</b>，不参与业务轨检索；
     * 真正的不一致方向是「向量写成功但治理元数据失败」，那被顺序排除了。
     */
    @Test
    @DisplayName("写入失败时方案停在写入失败状态且不丢可重试")
    void writeFailureKeepsProposalRetryable() {
        provenance.register("policy-2026", SourceAuthority.AUTHORITATIVE);
        saveFlag("f1");
        ApprovalService service = service(true);
        service.submit("f1", "营收口径", "营收按到账口径统计", "policy-2026", null);
        String proposalId = proposals.findByStatus(PlanStatus.PENDING_REVIEW, 10).get(0).id();
        // 让向量写入抛异常
        contentWriter.failing = true;

        service.approve(proposalId, "审核员甲", "依据充分");

        CurationProposal failed = proposals.findById(proposalId).orElseThrow();
        assertThat(failed.status()).isEqualTo(PlanStatus.WRITE_FAILED);
        assertThat(failed.failureReason()).isNotBlank();
        assertThat(failed.content()).isEqualTo("营收按到账口径统计");
        // 标记未被误置为已解决 —— 问题还没真正解决
        assertThat(flags.findById("f1").orElseThrow().status()).isEqualTo(FlagStatus.PENDING);
        // 治理条目已落库但仍是草稿，不参与业务轨检索
        assertThat(items.findByStatus(ItemStatus.DRAFT)).hasSize(1);
        assertThat(items.findByStatus(ItemStatus.ACTIVE)).isEmpty();
    }

    /**
     * 待审核积压量可观测。
     */
    @Test
    @DisplayName("待审核积压量可观测")
    void pendingBacklogIsObservable() {
        provenance.register("policy-2026", SourceAuthority.AUTHORITATIVE);
        saveFlag("f1");
        saveFlag("f2");
        ApprovalService service = service(true);
        service.submit("f1", "口径一", "正文一", "policy-2026", null);
        service.submit("f2", "口径二", "正文二", "policy-2026", null);

        assertThat(service.pendingBacklog()).isEqualTo(2);
        assertThat(service.pendingQueue(10)).hasSize(2);
    }

    /**
     * 方案携带其所属业务域 —— 审核者据此判断该按谁的规范审。
     */
    @Test
    @DisplayName("方案携带所属业务域")
    void proposalCarriesDomainId() {
        provenance.register("policy-2026", SourceAuthority.AUTHORITATIVE);
        saveFlag("f1", "sales");
        ApprovalService service = service(true);

        service.submit("f1", "销售口径", "销售按签约口径统计", "policy-2026", null);

        List<CurationProposal> queue = service.pendingQueue(10);
        assertThat(queue).hasSize(1);
        assertThat(queue.get(0).domainId()).isEqualTo("sales");
    }

    /**
     * 按域过滤待审核队列 —— 不同域的方案规范不同，混在一起审核者无从下手。
     */
    @Test
    @DisplayName("按域过滤只返回该域方案")
    void queueFiltersByDomain() {
        provenance.register("policy-2026", SourceAuthority.AUTHORITATIVE);
        saveFlag("f1", "sales");
        saveFlag("f2", "finance");
        ApprovalService service = service(true);
        service.submit("f1", "销售口径", "销售按签约口径统计", "policy-2026", null);
        service.submit("f2", "财务口径", "财务按到账口径统计", "policy-2026", null);

        List<CurationProposal> salesQueue = service.pendingQueue(10, "sales");

        assertThat(salesQueue).hasSize(1);
        assertThat(salesQueue.get(0).domainId()).isEqualTo("sales");
        assertThat(salesQueue.get(0).title()).isEqualTo("销售口径");
    }

    /**
     * 不指定域时返回全部域的方案。
     */
    @Test
    @DisplayName("不指定业务域时返回全部方案")
    void queueWithoutDomainReturnsAll() {
        provenance.register("policy-2026", SourceAuthority.AUTHORITATIVE);
        saveFlag("f1", "sales");
        saveFlag("f2", "finance");
        ApprovalService service = service(true);
        service.submit("f1", "销售口径", "销售按签约口径统计", "policy-2026", null);
        service.submit("f2", "财务口径", "财务按到账口径统计", "policy-2026", null);

        assertThat(service.pendingQueue(10, null)).hasSize(2);
        assertThat(service.pendingQueue(10, "  ")).hasSize(2);
    }

    /**
     * 域标识以标记上的为准 —— 标记是上报时确定归属的，比调用方传参可靠。
     */
    @Test
    @DisplayName("域标识以标记上的为准")
    void domainComesFromFlagNotFromCaller() {
        provenance.register("policy-2026", SourceAuthority.AUTHORITATIVE);
        saveFlag("f1", "sales");
        ApprovalService service = service(true);

        // 调用方传了另一个域 —— 不应覆盖标记上的域
        service.submitWithRelatedFlags(List.of("f1"), "销售口径", "正文", "policy-2026",
                null, "finance");

        assertThat(service.pendingQueue(10).get(0).domainId()).isEqualTo("sales");
    }

    /**
     * 保存一条待处理标记。
     *
     * @param id 标记标识
     */
    private void saveFlag(String id) {
        flags.save(KnowledgeFlag.pending(id, "business-agent", null, IssueType.MISSING,
                "缺一条营收口径", "营收按到账口径统计", Instant.now()));
    }

    /**
     * 构造一条属于指定业务域的标记。
     *
     * @param id       标记标识
     * @param domainId 业务域标识
     */
    private void saveFlag(String id, String domainId) {
        flags.save(KnowledgeFlag.pending(id, "business-agent", domainId, null, IssueType.MISSING,
                "缺一条营收口径", "营收按到账口径统计", Instant.now()));
    }

    /**
     * 模拟向量库写入 —— 可切换为失败态以验证失败路径。
     */
    private static class FakeContentWriter implements KnowledgeContentWriter {

        /** 已写入的内容。 */
        private final Map<String, String> contents = new LinkedHashMap<>();

        /** 是否让写入失败。 */
        private boolean failing;

        @Override
        public void write(String documentId, String title, String content) {
            if (failing) {
                throw new IllegalStateException("向量库不可用");
            }
            contents.put(documentId, title + "\n\n" + content);
        }

        /**
         * 当前记录数。
         *
         * @return 记录数
         */
        int size() {
            return contents.size();
        }
    }
}
