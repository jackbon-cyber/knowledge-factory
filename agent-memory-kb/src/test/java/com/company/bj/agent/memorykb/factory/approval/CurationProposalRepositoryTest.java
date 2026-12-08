package com.company.bj.agent.memorykb.factory.approval;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

/**
 * 修复方案与审核记录仓储测试。
 */
class CurationProposalRepositoryTest {

    /** 方案仓储。 */
    private CurationProposalRepository plans;

    /** 审核记录仓储。 */
    private CurationApprovalRepository approvals;

    /**
     * 每个用例前重建干净的表。
     */
    @BeforeEach
    void setUp() {
        DataSource dataSource = new SimpleDriverDataSource(new org.h2.Driver(),
            "jdbc:h2:mem:approval;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP TABLE IF EXISTS kb_curation_plan");
        jdbc.execute("DROP TABLE IF EXISTS kb_curation_approval");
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

        plans = new JdbcCurationProposalRepository(dataSource);
        approvals = new JdbcCurationApprovalRepository(dataSource);
    }

    /**
     * 待审核方案按提交时间升序返回 —— 最早的方案先审。
     */
    @Test
    @DisplayName("待审核方案按提交时间升序返回")
    void pendingPlansReturnedBySubmissionTime() {
        Instant base = Instant.parse("2026-01-01T00:00:00Z");
        plans.save(CurationProposal.pendingReview("p3", "f3", "标题三", "正文三",
                "src", "tr", base.plusSeconds(300)));
        plans.save(CurationProposal.pendingReview("p1", "f1", "标题一", "正文一",
                "src", "tr", base));
        plans.save(CurationProposal.pendingReview("p2", "f2", "标题二", "正文二",
                "src", "tr", base.plusSeconds(100)));

        List<CurationProposal> pending = plans.findByStatus(PlanStatus.PENDING_REVIEW, 10);

        assertThat(pending).extracting(CurationProposal::id).containsExactly("p1", "p2", "p3");
    }

    /**
     * 按标识能查回完整方案。
     */
    @Test
    @DisplayName("按标识能查回完整方案")
    void planCanBeFoundById() {
        Instant now = Instant.now();
        plans.save(CurationProposal.pendingReview("p1", "f1", "营收口径",
                "营收按到账口径统计", "policy-2026", "trace-1", now));

        CurationProposal found = plans.findById("p1").orElseThrow();

        assertThat(found.flagId()).isEqualTo("f1");
        assertThat(found.title()).isEqualTo("营收口径");
        assertThat(found.content()).isEqualTo("营收按到账口径统计");
        assertThat(found.sourceId()).isEqualTo("policy-2026");
        assertThat(found.traceId()).isEqualTo("trace-1");
        assertThat(found.status()).isEqualTo(PlanStatus.PENDING_REVIEW);
    }

    /**
     * 方案状态流转会被持久化 —— 保存是 upsert 语义。
     */
    @Test
    @DisplayName("方案状态流转会被持久化")
    void planStatusTransitionIsPersisted() {
        Instant now = Instant.now();
        plans.save(CurationProposal.pendingReview("p1", "f1", "标题", "正文", "src", "tr", now));

        plans.save(plans.findById("p1").orElseThrow().approve());

        assertThat(plans.findById("p1").orElseThrow().status()).isEqualTo(PlanStatus.APPROVED);
        assertThat(plans.countByStatus(PlanStatus.PENDING_REVIEW)).isZero();
        assertThat(plans.countByStatus(PlanStatus.APPROVED)).isEqualTo(1);
    }

    /**
     * 写入失败的原因被记录，方案不丢。
     */
    @Test
    @DisplayName("写入失败的原因被记录且方案不丢")
    void writeFailureKeepsPlanWithReason() {
        Instant now = Instant.now();
        plans.save(CurationProposal.pendingReview("p1", "f1", "标题", "正文", "src", "tr", now));

        plans.save(plans.findById("p1").orElseThrow().approve().markWriteFailed("向量库不可用"));

        CurationProposal failed = plans.findById("p1").orElseThrow();
        assertThat(failed.status()).isEqualTo(PlanStatus.WRITE_FAILED);
        assertThat(failed.failureReason()).isEqualTo("向量库不可用");
        assertThat(failed.content()).isEqualTo("正文");
    }

    /**
     * 按标记能反查方案 —— 支撑「同一标记不重复排队」。
     */
    @Test
    @DisplayName("按标记能反查方案")
    void plansCanBeFoundByFlagId() {
        Instant now = Instant.now();
        plans.save(CurationProposal.pendingReview("p1", "f1", "标题一", "正文一", "src", "tr", now));
        plans.save(CurationProposal.pendingReview("p2", "f1", "标题二", "正文二", "src", "tr", now));
        plans.save(CurationProposal.pendingReview("p3", "f2", "标题三", "正文三", "src", "tr", now));

        assertThat(plans.findByFlagId("f1")).extracting(CurationProposal::id)
                .containsExactly("p1", "p2");
        assertThat(plans.findByFlagId("f-none")).isEmpty();
    }

    /**
     * 审核记录只追加 —— 同一方案多次审核，历史不被覆盖。
     */
    @Test
    @DisplayName("审核记录只追加不被覆盖")
    void approvalsAreAppendOnly() {
        Instant base = Instant.parse("2026-01-01T00:00:00Z");
        approvals.append(CurationApproval.of("a1", "p1", ApprovalDecision.REJECTED,
                "审核员甲", base, "依据不足"));
        approvals.append(CurationApproval.of("a2", "p1", ApprovalDecision.APPROVED,
                "审核员乙", base.plusSeconds(60), "补充了信源"));

        List<CurationApproval> history = approvals.findByPlanId("p1");

        assertThat(history).hasSize(2);
        assertThat(history.get(0).decision()).isEqualTo(ApprovalDecision.REJECTED);
        assertThat(history.get(1).decision()).isEqualTo(ApprovalDecision.APPROVED);
        assertThat(history.get(1).reason()).isEqualTo("补充了信源");
    }

    /**
     * 按方案查不到审核记录时返回空。
     */
    @Test
    @DisplayName("按方案查不到审核记录时返回空")
    void noApprovalsYieldsEmptyList() {
        assertThat(approvals.findByPlanId("p-none")).isEmpty();
    }

    /**
     * 待审核积压量可统计 —— 审核是否跟得上产出可观测。
     */
    @Test
    @DisplayName("待审核积压量可统计")
    void pendingBacklogIsCountable() {
        Instant now = Instant.now();
        plans.save(CurationProposal.pendingReview("p1", "f1", "一", "正文", "src", "tr", now));
        plans.save(CurationProposal.pendingReview("p2", "f2", "二", "正文", "src", "tr", now));

        assertThat(plans.countByStatus(PlanStatus.PENDING_REVIEW)).isEqualTo(2);
    }
}
