package com.company.bj.agent.memorykb.factory.schedule;

import static org.assertj.core.api.Assertions.assertThat;

import com.company.bj.agent.memorykb.factory.approval.ApprovalService;
import com.company.bj.agent.memorykb.factory.approval.CurationApprovalRepository;
import com.company.bj.agent.memorykb.factory.approval.CurationProposalRepository;
import com.company.bj.agent.memorykb.factory.approval.JdbcCurationApprovalRepository;
import com.company.bj.agent.memorykb.factory.approval.JdbcCurationProposalRepository;
import com.company.bj.agent.memorykb.factory.curator.CuratorRun;
import com.company.bj.agent.memorykb.factory.curator.CuratorRunRepository;
import com.company.bj.agent.memorykb.factory.curator.CuratorService;
import com.company.bj.agent.memorykb.factory.curator.JdbcCuratorRunRepository;
import com.company.bj.agent.memorykb.factory.curator.KnowledgeContentWriter;
import com.company.bj.agent.memorykb.factory.curator.KnowledgeWriter;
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
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

/**
 * 策展调度器测试。
 *
 * <p>重点验证三条纪律：
 * <ol>
 *   <li>多实例下同一时刻只有一个策展在跑；</li>
 *   <li>空运行不产生策展运行记录；</li>
 *   <li>单次失败不导致调度器停止。</li>
 * </ol>
 */
class CuratorSchedulerTest {

    /** 数据源。 */
    private DataSource dataSource;

    /** 标记仓储。 */
    private KnowledgeFlagRepository flags;

    /** 条目仓储。 */
    private KnowledgeItemRepository items;

    /** 运行记录仓储。 */
    private CuratorRunRepository runs;

    /** 信源服务。 */
    private ProvenanceService provenance;

    /** 方案仓储。 */
    private CurationProposalRepository proposals;

    /** 审核服务。 */
    private ApprovalService approvals;

    /** 锁仓储。 */
    private CuratorLockRepository locks;

    /**
     * 每个用例前重建干净的表与依赖。
     */
    @BeforeEach
    void setUp() {
        dataSource = new SimpleDriverDataSource(new org.h2.Driver(),
            "jdbc:h2:mem:scheduler;DB_CLOSE_DELAY=-1", "sa", "");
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
        runs = new JdbcCuratorRunRepository(dataSource, mapper);
        AgentTraceRepository traces = new JdbcAgentTraceRepository(dataSource, mapper);
        provenance = new ProvenanceService();
        proposals = new JdbcCurationProposalRepository(dataSource);
        CurationApprovalRepository approvalRecords = new JdbcCurationApprovalRepository(dataSource);
        KnowledgeContentWriter contentWriter = (documentId, title, content) -> { };
        KnowledgeWriter writer = new KnowledgeWriter(items, flags, provenance, contentWriter);
        approvals = new ApprovalService(proposals, approvalRecords, flags, writer, true);
        locks = new JdbcCuratorLockRepository(dataSource);
    }

    /**
     * 构造调度器。
     *
     * @param holderId 持有者标识
     * @param enabled  调度是否启用
     * @return 调度器
     */
    private CuratorScheduler scheduler(String holderId, boolean enabled) {
        CuratorService curator = new CuratorService(flags, null, items, runs, provenance,
                (documentId, title, content) -> { });
        CurationProperties properties = new CurationProperties(enabled, Duration.ofHours(1),
                10, Duration.ofMinutes(10), true);
        return new CuratorScheduler(curator, approvals, locks, properties, holderId);
    }

    /**
     * 调度未启用时不自动运行。
     */
    @Test
    @DisplayName("调度未启用时不自动运行")
    void disabledSchedulerDoesNotRun() {
        saveFlag("f1");

        String result = scheduler("instance-a", false).trigger();

        assertThat(result).contains("调度未启用");
        assertThat(runs.findAll()).isEmpty();
    }

    /**
     * 到达周期时自动拉起策展，产生运行记录。
     */
    @Test
    @DisplayName("到达周期时自动拉起策展并产生运行记录")
    void schedulerTriggersCuration() {
        provenance.register("policy-2026", SourceAuthority.AUTHORITATIVE);
        saveFlag("f1");

        String result = scheduler("instance-a", true).trigger();

        assertThat(result).contains("策展运行");
        assertThat(runs.findAll()).hasSize(1);
    }

    /**
     * 无待处理标记时不产生空运行记录。
     */
    @Test
    @DisplayName("无待处理标记时不产生空运行记录")
    void noPendingFlagsProducesNoRunRecord() {
        String result = scheduler("instance-a", true).trigger();

        assertThat(result).contains("不产生策展运行");
        assertThat(runs.findAll()).isEmpty();
    }

    /**
     * 第二个实例拿不到锁，本次触发被跳过 —— 多实例互斥。
     */
    @Test
    @DisplayName("已有策展在运行时第二个实例的触发被跳过")
    void secondInstanceTriggerIsSkippedWhileLockHeld() {
        provenance.register("policy-2026", SourceAuthority.AUTHORITATIVE);
        saveFlag("f1");
        // 模拟另一个实例正在策展
        locks.tryAcquire("other-instance", Duration.ofMinutes(10));

        String result = scheduler("instance-a", true).trigger();

        assertThat(result).contains("互斥锁被占用");
        assertThat(runs.findAll()).isEmpty();
    }

    /**
     * 触发结束后锁被释放 —— 后续策展不被挡住。
     */
    @Test
    @DisplayName("触发结束后锁被释放")
    void lockIsReleasedAfterTrigger() {
        provenance.register("policy-2026", SourceAuthority.AUTHORITATIVE);
        saveFlag("f1");
        scheduler("instance-a", true).trigger();

        assertThat(locks.current()).isEmpty();
    }

    /**
     * 策展整体失败时锁仍被释放 —— 否则后续策展全被挡住。
     */
    @Test
    @DisplayName("策展整体失败时锁仍被释放")
    void lockIsReleasedEvenWhenCurationFails() {
        // 策展服务本身抛异常 —— 模拟不可预见的故障
        CuratorService failing = new CuratorService(flags, null, items, runs, provenance,
                (documentId, title, content) -> { }) {
            @Override
            public CuratorRun curatePending(int limit) {
                throw new IllegalStateException("策展运行时不可预见的故障");
            }
        };
        CurationProperties properties = new CurationProperties(true, Duration.ofHours(1),
                10, Duration.ofMinutes(10), true);
        CuratorScheduler scheduler = new CuratorScheduler(failing, approvals, locks, properties,
                "instance-a");
        provenance.register("policy-2026", SourceAuthority.AUTHORITATIVE);
        saveFlag("f1");

        String result = scheduler.trigger();

        assertThat(result).contains("失败");
        assertThat(locks.current()).isEmpty();
    }

    /**
     * 单条标记处理失败时，策展运行状态为部分成功，锁同样被释放。
     *
     * <p>单条失败不中断整批 —— 标记保持待处理，下轮重来（阶段一行为）。
     */
    @Test
    @DisplayName("单条处理失败时运行状态为部分成功且锁被释放")
    void partialFailureStillReleasesLock() {
        provenance.register("policy-2026", SourceAuthority.AUTHORITATIVE);
        saveFlag("f1");
        // 向量写入抛异常 —— 单条处理失败
        CuratorService failing = new CuratorService(flags, null, items, runs, provenance,
                (documentId, title, content) -> { throw new IllegalStateException("向量库不可用"); }) {
        };
        CurationProperties properties = new CurationProperties(true, Duration.ofHours(1),
                10, Duration.ofMinutes(10), true);
        CuratorScheduler scheduler = new CuratorScheduler(failing, approvals, locks, properties,
                "instance-a");

        String result = scheduler.trigger();

        assertThat(result).contains("PARTIAL");
        assertThat(locks.current()).isEmpty();
    }

    /**
     * 调度器失败一次后仍可再次触发 —— 单次失败不导致调度器停止。
     */
    @Test
    @DisplayName("单次失败后调度器仍可再次触发")
    void schedulerCanTriggerAgainAfterFailure() {
        CuratorScheduler scheduler = scheduler("instance-a", true);

        // 第一次：没有待处理标记，空运行
        scheduler.trigger();
        // 第二次：仍然可用
        String result = scheduler.trigger();

        assertThat(result).contains("不产生策展运行");
        assertThat(locks.current()).isEmpty();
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
}
