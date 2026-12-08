package com.company.bj.agent.memorykb.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.company.bj.agent.memorykb.factory.approval.ApprovalService;
import com.company.bj.agent.memorykb.factory.approval.CurationApproval;
import com.company.bj.agent.memorykb.factory.approval.CurationApprovalRepository;
import com.company.bj.agent.memorykb.factory.approval.CurationProposal;
import com.company.bj.agent.memorykb.factory.approval.CurationProposalRepository;
import com.company.bj.agent.memorykb.factory.approval.JdbcCurationApprovalRepository;
import com.company.bj.agent.memorykb.factory.approval.JdbcCurationProposalRepository;
import com.company.bj.agent.memorykb.factory.curator.KnowledgeContentWriter;
import com.company.bj.agent.memorykb.factory.curator.KnowledgeWriter;
import com.company.bj.agent.memorykb.factory.flag.IssueType;
import com.company.bj.agent.memorykb.factory.flag.JdbcKnowledgeFlagRepository;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlag;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlagRepository;
import com.company.bj.agent.memorykb.factory.item.ItemStatus;
import com.company.bj.agent.memorykb.factory.item.JdbcKnowledgeItemRepository;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItemRepository;
import com.company.bj.agent.memorykb.factory.provenance.ProvenanceService;
import com.company.bj.agent.memorykb.factory.provenance.SourceAuthority;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import javax.sql.DataSource;
import org.assertj.core.api.Assertions;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 策展审核端点测试。
 *
 * <p>用独立数据源 + 真实组件装配，不加载完整应用上下文 ——
 * 端点测试要验的是端点行为，不是整个应用能否启动。
 */
class CurationApprovalControllerTest {

    /** 被测端点。 */
    private MockMvc mockMvc;

    /** 审核服务。 */
    private ApprovalService approvals;

    /** 标记仓储。 */
    private KnowledgeFlagRepository flags;

    /** 条目仓储。 */
    private KnowledgeItemRepository items;

    /** 信源服务。 */
    private ProvenanceService provenance;

    /** JSON 序列化器。 */
    private final ObjectMapper mapper = new ObjectMapper();

    /**
     * 每个用例前重建干净的表与依赖。
     */
    @BeforeEach
    void setUp() {
        DataSource dataSource = new SimpleDriverDataSource(new org.h2.Driver(),
            "jdbc:h2:mem:approvalctl;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP TABLE IF EXISTS kb_curation_plan");
        jdbc.execute("DROP TABLE IF EXISTS kb_curation_approval");
        jdbc.execute("DROP TABLE IF EXISTS kb_flag");
        jdbc.execute("DROP TABLE IF EXISTS kb_knowledge_item");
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

        CurationProposalRepository proposals = new JdbcCurationProposalRepository(dataSource);
        CurationApprovalRepository approvalsRepo = new JdbcCurationApprovalRepository(dataSource);
        flags = new JdbcKnowledgeFlagRepository(dataSource);
        items = new JdbcKnowledgeItemRepository(dataSource, mapper);
        provenance = new ProvenanceService();
        KnowledgeContentWriter contentWriter = (documentId, title, content) -> { };
        KnowledgeWriter writer = new KnowledgeWriter(items, flags, provenance, contentWriter);
        approvals = new ApprovalService(proposals, approvalsRepo, flags, writer, true);

        mockMvc = MockMvcBuilders
                .standaloneSetup(new CurationApprovalController(approvals))
                .build();
    }

    /**
     * 待审核队列能查到待审核方案，并带上闸门状态。
     */
    @Test
    @DisplayName("待审核队列能查到方案并带闸门状态")
    void queueReturnsPendingProposals() throws Exception {
        submitSampleProposal();

        mockMvc.perform(get("/api/curation/approval/queue"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pendingCount").value(1))
                .andExpect(jsonPath("$.gateEnabled").value(true))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].flagId").value("f1"))
                .andExpect(jsonPath("$.items[0].status").value("PENDING_REVIEW"));
    }

    /**
     * 按标记反查方案。
     */
    @Test
    @DisplayName("按标记反查方案")
    void byFlagReturnsProposals() throws Exception {
        submitSampleProposal();

        mockMvc.perform(get("/api/curation/approval/by-flag/f1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].title").value("营收口径"));
    }

    /**
     * 标记无方案时返回空列表，不是错误。
     */
    @Test
    @DisplayName("标记无方案时返回空列表")
    void byFlagReturnsEmptyWhenNoProposal() throws Exception {
        mockMvc.perform(get("/api/curation/approval/by-flag/f-none"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    /**
     * 批准动作触发写入，并留下审核历史。
     */
    @Test
    @DisplayName("批准动作触发写入并留下审核历史")
    void approveTriggersWriteAndRecordsHistory() throws Exception {
        submitSampleProposal();
        String proposalId = approvals.pendingQueue(10).get(0).id();

        mockMvc.perform(post("/api/curation/approval/" + proposalId + "/approve")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(approvalBody("审核员甲", "依据充分"))))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/curation/approval/" + proposalId + "/history"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].decision").value("APPROVED"))
                .andExpect(jsonPath("$[0].reviewer").value("审核员甲"));
    }

    /**
     * 驳回动作不写知识库。
     */
    @Test
    @DisplayName("驳回动作不写知识库")
    void rejectDoesNotWrite() throws Exception {
        submitSampleProposal();
        String proposalId = approvals.pendingQueue(10).get(0).id();

        mockMvc.perform(post("/api/curation/approval/" + proposalId + "/reject")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(approvalBody("审核员甲", "依据不足"))))
                .andExpect(status().isOk());

        Assertions.assertThat(items.findByStatus(ItemStatus.DRAFT)).isEmpty();
    }

    /**
     * 审核不存在的方案给出可区分的说明，不报 500。
     */
    @Test
    @DisplayName("审核不存在的方案给出可区分的说明")
    void approvingUnknownProposalReturnsReadableMessage() throws Exception {
        mockMvc.perform(post("/api/curation/approval/p-none/approve")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(approvalBody("审核员甲", null))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value(Matchers.containsString("方案不存在")));
    }

    /**
     * 提交一条示例方案。
     */
    private void submitSampleProposal() {
        provenance.register("policy-2026", SourceAuthority.AUTHORITATIVE);
        flags.save(KnowledgeFlag.pending("f1", "business-agent", null, IssueType.MISSING,
                "缺一条营收口径", "营收按到账口径统计", Instant.now()));
        approvals.submit("f1", "营收口径", "营收按到账口径统计", "policy-2026", null);
    }

    /**
     * 构造审核请求体。
     *
     * @param reviewer 审核者
     * @param reason   理由
     * @return 请求体
     */
    private Map<String, String> approvalBody(String reviewer, String reason) {
        Map<String, String> body = new HashMap<>();
        body.put("reviewer", reviewer);
        body.put("reason", reason);
        return body;
    }
}
