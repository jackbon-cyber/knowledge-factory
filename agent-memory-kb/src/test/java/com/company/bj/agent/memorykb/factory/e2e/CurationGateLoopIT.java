package com.company.bj.agent.memorykb.factory.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.company.bj.agent.memorykb.factory.approval.ApprovalService;
import com.company.bj.agent.memorykb.factory.approval.CurationApproval;
import com.company.bj.agent.memorykb.factory.approval.CurationApprovalRepository;
import com.company.bj.agent.memorykb.factory.approval.CurationProposal;
import com.company.bj.agent.memorykb.factory.approval.CurationProposalRepository;
import com.company.bj.agent.memorykb.factory.approval.JdbcCurationApprovalRepository;
import com.company.bj.agent.memorykb.factory.approval.JdbcCurationProposalRepository;
import com.company.bj.agent.memorykb.factory.approval.PlanStatus;
import com.company.bj.agent.memorykb.factory.curator.CuratorRun;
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
import com.company.bj.agent.memorykb.factory.schedule.CurationProperties;
import com.company.bj.agent.memorykb.factory.schedule.CuratorLockRepository;
import com.company.bj.agent.memorykb.factory.schedule.CuratorScheduler;
import com.company.bj.agent.memorykb.factory.schedule.JdbcCuratorLockRepository;
import com.company.bj.agent.memorykb.factory.trace.AgentTraceRepository;
import com.company.bj.agent.memorykb.factory.trace.JdbcAgentTraceRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

/**
 * 阶段二端到端测试：调度 → 闸门 → 审核 → 写入。
 *
 * <p>这是阶段二的核心验收断言 —— 定时触发 + 闸门拦截。
 */
class CurationGateLoopIT {

    /**
     * 标记的主题 —— 策展按它精确匹配权威信源。
     *
     * <p>它必须与 {@link #saveFlag} 写入的 {@code description} <b>完全一致</b>：
     * 策展把标记描述当作主题去查信源映射，两边对不上就会「找不到信源」，
     * 标记保持待处理 —— 这在阶段三是<b>正确行为</b>，但会让用例断言失败。
     */
    private static final String FLAG_TOPIC = "缺一条营收口径";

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

    /** 锁仓储。 */
    private CuratorLockRepository locks;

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
            "jdbc:h2:mem:gateloop;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP TABLE IF EXISTS kb_curation_plan");
        jdbc.execute("DROP TABLE IF EXISTS kb_curation_approval");
        jdbc.execute("DROP TABLE IF EXISTS kb_curator_lock");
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
            CREATE TABLE kb_curator_lock (
                id VARCHAR(36) PRIMARY KEY, holder VARCHAR(128) NOT NULL,
                acquired_at TIMESTAMP NOT NULL, expires_at TIMESTAMP NOT NULL)""");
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
        locks = new JdbcCuratorLockRepository(dataSource);

        KnowledgeWriter writer = new KnowledgeWriter(items, flags, provenance, knowledgeBase);
        approvals = new ApprovalService(proposals, approvalsRepo, flags, writer, true);
        curator = new CuratorService(flags, traces, items, runs, provenance, knowledgeBase);
        curator.attachApprovalService(approvals, true);
    }

    /**
     * 定时触发 → 产出待审核方案 → 知识库未被修改 → 审核批准 → 写入。
     */
    @Test
    @DisplayName("定时触发产出待审核方案批准后才写入知识库")
    void scheduledTriggerProducesProposalApprovedBeforeWrite() {
        registerAuthoritativeSource("finance-policy-2026");
        saveFlag("f1", "营收口径按到账口径统计");

        // ---- 定时触发 ----
        String triggerResult = scheduler("instance-a", true).trigger();

        assertThat(triggerResult).contains("策展运行");

        // ---- 闸门拦住了：知识库未被修改 ----
        assertThat(items.findByStatus(ItemStatus.DRAFT)).isEmpty();
        assertThat(knowledgeBase.search("营收口径")).isEmpty();
        assertThat(flags.findByStatus(FlagStatus.PENDING)).hasSize(1);

        // ---- 产出待审核方案 ----
        List<CurationProposal> pending = approvals.pendingQueue(10);
        assertThat(pending).hasSize(1);
        CurationProposal proposal = pending.get(0);
        assertThat(proposal.status()).isEqualTo(PlanStatus.PENDING_REVIEW);
        assertThat(proposal.flagId()).isEqualTo("f1");
        assertThat(proposal.sourceId()).isEqualTo("finance-policy-2026");

        // ---- 审核批准后才写入 ----
        String approveResult = approvals.approve(proposal.id(), "审核员甲", "依据充分");

        assertThat(approveResult).contains("已批准");
        // 批准 = 确认可用 —— 条目此刻从草稿转为生效（阶段三 design.md D11）
        List<KnowledgeItem> written = items.findByStatus(ItemStatus.ACTIVE);
        assertThat(written).hasSize(1);
        assertThat(written.get(0).version()).isEqualTo(1);
        assertThat(written.get(0).sourceRefs()).hasSize(1);
        assertThat(flags.findByStatus(FlagStatus.RESOLVED)).hasSize(1);
        assertThat(flags.findByStatus(FlagStatus.PENDING)).isEmpty();
        assertThat(knowledgeBase.search("营收口径")).hasSize(1);
    }

    /**
     * 驳回路径：知识库未被修改，方案内容保留可再提交。
     */
    @Test
    @DisplayName("驳回后知识库未被修改且方案可再提交")
    void rejectedProposalDoesNotWriteAndCanResubmit() {
        registerAuthoritativeSource("finance-policy-2026");
        saveFlag("f1", "营收口径按到账口径统计");
        scheduler("instance-a", true).trigger();
        String proposalId = approvals.pendingQueue(10).get(0).id();

        String rejectResult = approvals.reject(proposalId, "审核员甲", "依据不足");

        assertThat(rejectResult).contains("已驳回");
        assertThat(items.findByStatus(ItemStatus.DRAFT)).isEmpty();
        assertThat(knowledgeBase.search("营收口径")).isEmpty();
        assertThat(flags.findByStatus(FlagStatus.PENDING)).hasSize(1);

        // 方案内容与依据保留，可再提交
        CurationProposal rejected = proposals.findById(proposalId).orElseThrow();
        assertThat(rejected.content()).isEqualTo("营收口径按到账口径统计");
        assertThat(rejected.sourceId()).isEqualTo("finance-policy-2026");

        approvals.resubmit(proposalId);
        assertThat(proposals.findById(proposalId).orElseThrow().status())
                .isEqualTo(PlanStatus.PENDING_REVIEW);

        // 审核历史保留
        List<CurationApproval> history = approvals.approvalHistory(proposalId);
        assertThat(history).hasSize(1);
        assertThat(history.get(0).decision().name()).isEqualTo("REJECTED");
    }

    /**
     * 两个实例同时触发，只有一个进入执行，另一个被拒绝。
     */
    @Test
    @DisplayName("两个实例同时触发只有一个进入执行")
    void concurrentTriggersOnlyOneExecutes() {
        registerAuthoritativeSource("finance-policy-2026");
        saveFlag("f1", "营收口径按到账口径统计");

        // 实例 A 先拿到锁并持有
        locks.tryAcquire("instance-a", Duration.ofMinutes(10));

        // 实例 B 的触发被拒绝
        String resultB = scheduler("instance-b", true).trigger();

        assertThat(resultB).contains("互斥锁被占用");
        // 没有产生任何策展运行记录 —— 被拒绝的触发不写记录
        assertThat(runs.findAll()).isEmpty();
        // 也没有产出方案 —— 被拒绝的触发不做任何业务动作
        assertThat(approvals.pendingQueue(10)).isEmpty();
    }

    /**
     * 调度开启后能自动产出待审核方案；无待处理标记时不产生空运行记录。
     */
    @Test
    @DisplayName("调度开启后自动产出方案且无待处理标记时不产生空运行")
    void schedulerProducesProposalsAndSkipsEmptyRuns() {
        CuratorScheduler scheduler = scheduler("instance-a", true);

        // 第一轮：没有待处理标记 —— 不产生空运行
        scheduler.trigger();
        assertThat(runs.findAll()).isEmpty();

        // 第二轮：有标记 —— 自动产出待审核方案
        registerAuthoritativeSource("finance-policy-2026");
        saveFlag("f1", "营收口径按到账口径统计");
        scheduler.trigger();

        assertThat(runs.findAll()).hasSize(1);
        assertThat(approvals.pendingQueue(10)).hasSize(1);
    }

    /**
     * 闸门关闭时自动写入，运行记录中可看出闸门状态。
     */
    @Test
    @DisplayName("闸门关闭时自动写入且运行记录留痕")
    void gateDisabledWritesDirectlyAndRecordsGateState() {
        registerAuthoritativeSource("finance-policy-2026");
        saveFlag("f1", "营收口径按到账口径统计");
        // 换成闸门关闭的装配
        KnowledgeWriter writer = new KnowledgeWriter(items, flags, provenance, knowledgeBase);
        ApprovalService openGateApprovals = new ApprovalService(proposals,
                new JdbcCurationApprovalRepository(dataSource), flags, writer, false);
        CuratorService openGateCurator = new CuratorService(flags, null, items, runs, provenance,
                knowledgeBase);
        openGateCurator.attachApprovalService(openGateApprovals, false);
        CurationProperties properties = new CurationProperties(true, Duration.ofHours(1),
                10, Duration.ofMinutes(10), false);
        CuratorScheduler scheduler = new CuratorScheduler(openGateCurator, openGateApprovals,
                locks, properties, "instance-a");

        scheduler.trigger();

        // 闸门关闭 —— 直接写入
        // 闸门关闭时没有「批准」动作，条目同样须生效 ——
        // 否则「写但不审」会退化成「写完但业务轨看不见」。
        assertThat(items.findByStatus(ItemStatus.ACTIVE)).hasSize(1);
        assertThat(flags.findByStatus(FlagStatus.RESOLVED)).hasSize(1);
        // 运行记录留痕：可看出闸门处于关闭状态
        List<CuratorRun> runRecords = runs.findAll();
        assertThat(runRecords).hasSize(1);
        assertThat(runRecords.get(0).approvalGateEnabled()).isFalse();
        assertThat(runRecords.get(0).bypassedApproval()).isTrue();
    }

    /**
     * 构造调度器。
     *
     * @param holderId 持有者标识
     * @param enabled  调度是否启用
     * @return 调度器
     */
    private CuratorScheduler scheduler(String holderId, boolean enabled) {
        CurationProperties properties = new CurationProperties(enabled, Duration.ofHours(1),
                10, Duration.ofMinutes(10), true);
        return new CuratorScheduler(curator, approvals, locks, properties, holderId);
    }

    /**
     * 保存一条待处理标记。
     *
     * @param id      标记标识
     * @param content 修正建议
     */
    private void saveFlag(String id, String content) {
        flags.save(KnowledgeFlag.pending(id, "business-agent", null, IssueType.MISSING,
                FLAG_TOPIC, content, Instant.now()));
    }

    /**
     * 登记权威信源，并<b>把它绑定到标记的主题上</b>。
     *
     * <p><b>为什么必须绑主题</b>：
     * 阶段三 D4 移除了「恰好只有一个权威信源就用它」的退化路径 ——
     * 那条分支会让「主题映射配错了」看起来「好像能跑」，
     * 主题匹配就永远得不到真正验证。
     * 现在策展<b>按标记的描述（即主题）精确匹配</b>信源，
     * 找不到就保持待处理。
     *
     * <p>因此本用例必须走 {@code registerForTopic}：
     * 只登记信源等级而不绑定主题，策展会正确地「什么都不做」——
     * 这正是阶段三想要的行为（配置缺失要立刻暴露，而不是静默兜底）。
     *
     * @param sourceId 信源标识
     */
    private void registerAuthoritativeSource(String sourceId) {
        provenance.registerForTopic(FLAG_TOPIC, sourceId, SourceAuthority.AUTHORITATIVE);
    }
}
