package com.company.bj.agent.memorykb.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.company.bj.agent.memorykb.factory.approval.CurationProposalRepository;
import com.company.bj.agent.memorykb.factory.approval.JdbcCurationProposalRepository;
import com.company.bj.agent.memorykb.factory.consistency.ConsistencyAuditor;
import com.company.bj.agent.memorykb.factory.flag.FlagAgingService;
import com.company.bj.agent.memorykb.factory.flag.JdbcKnowledgeFlagRepository;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlagRepository;
import com.company.bj.agent.memorykb.factory.item.ItemStatus;
import com.company.bj.agent.memorykb.factory.item.ItemType;
import com.company.bj.agent.memorykb.factory.item.JdbcKnowledgeItemRepository;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItem;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItemRepository;
import com.company.bj.agent.memorykb.factory.item.LegacyItemMigrationService;
import com.company.bj.agent.memorykb.factory.provenance.ProvenanceQueryService;
import com.company.bj.agent.memorykb.factory.provenance.ProvenanceService;
import com.company.bj.agent.memorykb.factory.provenance.SourceAuthority;
import com.company.bj.agent.memorykb.factory.provenance.SourceRef;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 知识治理运维接口测试。
 *
 * <p>验证三件事：
 * <ol>
 *   <li>五个端点都能正常返回；</li>
 *   <li>失败路径给出<b>可区分</b>的结果，而不是空指针或 500；</li>
 *   <li>巡检在向量库不可用时报告「无法检查」而非「无脱节」。</li>
 * </ol>
 */
class KnowledgeGovernanceControllerTest {

    /** 条目仓储。 */
    private KnowledgeItemRepository items;

    /** 标记仓储。 */
    private KnowledgeFlagRepository flags;

    /** 溯源反查服务。 */
    private ProvenanceQueryService provenance;

    /** 测试客户端。 */
    private MockMvc mockMvc;

    /**
     * 每个用例前重建干净的表与依赖。
     */
    @BeforeEach
    void setUp() {
        DataSource dataSource = new SimpleDriverDataSource(new org.h2.Driver(),
                "jdbc:h2:mem:govctl;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP TABLE IF EXISTS kb_flag");
        jdbc.execute("DROP TABLE IF EXISTS kb_knowledge_item");
        jdbc.execute("DROP TABLE IF EXISTS kb_curation_plan");
        jdbc.execute("""
            CREATE TABLE kb_curation_plan (
                id VARCHAR(36) PRIMARY KEY, flag_id VARCHAR(36) NOT NULL,
                domain_id VARCHAR(64) NOT NULL DEFAULT 'default',
                title VARCHAR(256) NOT NULL, content TEXT NOT NULL,
                source_id VARCHAR(128), trace_id VARCHAR(36), status VARCHAR(16) NOT NULL,
                submitted_at TIMESTAMP NOT NULL, written_at TIMESTAMP,
                failure_reason VARCHAR(512), related_flag_ids TEXT)""");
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

        ObjectMapper mapper = new ObjectMapper();
        items = new JdbcKnowledgeItemRepository(dataSource, mapper);
        flags = new JdbcKnowledgeFlagRepository(dataSource);
        provenance = new ProvenanceQueryService(items);
        ProvenanceService provenanceService = new ProvenanceService();
        provenanceService.register("policy-2026", SourceAuthority.AUTHORITATIVE);

        // 向量库客户端传 null —— 巡检会显式报告「无法检查」
        ConsistencyAuditor auditor = new ConsistencyAuditor(items, null, "knowledge");
        FlagAgingService aging = new FlagAgingService(flags, Duration.ofMinutes(1));
        CurationProposalRepository proposals = new JdbcCurationProposalRepository(dataSource);
        LegacyItemMigrationService migration =
                new LegacyItemMigrationService(items, flags, proposals);

        mockMvc = MockMvcBuilders
                .standaloneSetup(new KnowledgeGovernanceController(items, provenance, auditor,
                        aging, migration))
                .build();
    }

    /**
     * 在效条目查询：只返回已生效且在效的条目。
     */
    @Test
    @DisplayName("在效条目查询只返回已生效条目")
    void effectiveItemsReturnsOnlyActive() throws Exception {
        saveActiveItem("i1", "doc1");
        saveDraftItem("i2", "doc2");

        mockMvc.perform(get("/api/governance/items/effective"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].itemId").value("i1"))
                .andExpect(jsonPath("$[0].status").value("ACTIVE"));
    }

    /**
     * 按版本查回：归档版本仍能查到。
     */
    @Test
    @DisplayName("按版本查回包含归档版本")
    void versionsIncludesArchived() throws Exception {
        saveActiveItem("i1", "doc1");
        saveArchivedItem("i2", "doc1");

        mockMvc.perform(get("/api/governance/items/versions").param("documentId", "doc1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    /**
     * 溯源反查：条目存在且有溯源。
     */
    @Test
    @DisplayName("溯源反查返回信源出处")
    void provenanceReturnsSourceRefs() throws Exception {
        Instant now = Instant.now();
        List<SourceRef> refs = List.of(SourceRef.of("policy-2026", "第 3 章",
                SourceAuthority.AUTHORITATIVE, now));
        KnowledgeItem item = new KnowledgeItem("i1", "doc1", ItemType.DOMAIN,
                "营收口径", 1, now, ItemStatus.ACTIVE, refs, now);
        items.save(item);

        mockMvc.perform(get("/api/governance/items/i1/provenance"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itemFound").value(true))
                .andExpect(jsonPath("$.hasProvenance").value(true))
                .andExpect(jsonPath("$.sourceRefs.length()").value(1));
    }

    /**
     * 溯源反查失败路径：条目不存在，返回可区分结果而非空指针。
     */
    @Test
    @DisplayName("反查不存在的条目给出可区分结果")
    void provenanceOfUnknownItemIsDistinguishable() throws Exception {
        mockMvc.perform(get("/api/governance/items/i-none/provenance"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itemFound").value(false))
                .andExpect(jsonPath("$.hasProvenance").value(false));
    }

    /**
     * 一致性巡检：向量库不可用时报告「无法检查」，不谎称无脱节。
     */
    @Test
    @DisplayName("向量库不可用时巡检报告无法检查")
    void consistencyReportsUnavailableVectorStore() throws Exception {
        saveActiveItem("i1", "doc1");

        mockMvc.perform(get("/api/governance/consistency"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vectorStoreAvailable").value(false))
                .andExpect(jsonPath("$.confirmedConsistent").value(false))
                .andExpect(jsonPath("$.relationalCount").value(1));
    }

    /**
     * 老化清理：超时的待处理标记被置为已失效，原始记录保留。
     */
    @Test
    @DisplayName("老化清理把超时标记置为已失效")
    void agingCleansStaleFlags() throws Exception {
        saveOldFlag("f1");

        mockMvc.perform(post("/api/governance/flags/aging"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(1))
                .andExpect(jsonPath("$.cleanedIds[0]").value("f1"));
    }

    /**
     * 老化清理：无超时标记时不清理。
     */
    @Test
    @DisplayName("老化清理在没有超时标记时不清理")
    void agingDoesNothingWhenNoStaleFlag() throws Exception {
        mockMvc.perform(post("/api/governance/flags/aging"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(0));
    }

    /**
     * 迁移预览：只报告不改动 —— 数据状态不变。
     */
    @Test
    @DisplayName("迁移预览只报告不改数据")
    void migrationPreviewDoesNotChangeData() throws Exception {
        saveDraftItem("i1", "doc1");

        mockMvc.perform(get("/api/governance/migration/legacy-items"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("REVIEWED_ONLY"))
                .andExpect(jsonPath("$.draftCount").value(1))
                .andExpect(jsonPath("$.activeCount").value(0));

        // 关键断言：预览不写库
        assertThat(items.findByStatus(ItemStatus.ACTIVE)).isEmpty();
        assertThat(items.findByStatus(ItemStatus.DRAFT)).hasSize(1);
    }

    /**
     * 执行迁移：草稿条目被迁为生效。
     */
    @Test
    @DisplayName("执行迁移把草稿条目置为生效")
    void migrationActivatesDraftItems() throws Exception {
        saveDraftItem("i1", "doc1");

        mockMvc.perform(post("/api/governance/migration/legacy-items")
                        .param("mode", "INCLUDE_UNREVIEWED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("INCLUDE_UNREVIEWED"))
                .andExpect(jsonPath("$.migratedIds.length()").value(1));

        assertThat(items.findByStatus(ItemStatus.ACTIVE)).hasSize(1);
        assertThat(items.findByStatus(ItemStatus.DRAFT)).isEmpty();
    }

    /**
     * 非法模式回退到保守模式 —— 不能因为参数写错就按激进模式执行。
     */
    @Test
    @DisplayName("非法迁移模式回退到保守模式")
    void invalidModeFallsBackToConservative() throws Exception {
        saveDraftItem("i1", "doc1");

        mockMvc.perform(post("/api/governance/migration/legacy-items")
                        .param("mode", "随便写的"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("REVIEWED_ONLY"));

        // 保守模式下没人审过的草稿不该被迁成生效
        assertThat(items.findByStatus(ItemStatus.ACTIVE)).isEmpty();
    }

    /**
     * 保存一条已生效的条目。
     *
     * @param id         条目标识
     * @param documentId 文档标识
     */
    private void saveActiveItem(String id, String documentId) {
        Instant now = Instant.now();
        items.save(new KnowledgeItem(id, documentId, ItemType.DOMAIN, "营收口径", 1,
                now.minusSeconds(60), ItemStatus.ACTIVE, List.of(), now));
    }

    /**
     * 保存一条草稿条目。
     *
     * @param id         条目标识
     * @param documentId 文档标识
     */
    private void saveDraftItem(String id, String documentId) {
        Instant now = Instant.now();
        items.save(new KnowledgeItem(id, documentId, ItemType.DOMAIN, "营收口径", 1,
                now.minusSeconds(60), ItemStatus.DRAFT, List.of(), now));
    }

    /**
     * 保存一条归档条目。
     *
     * @param id         条目标识
     * @param documentId 文档标识
     */
    private void saveArchivedItem(String id, String documentId) {
        Instant now = Instant.now();
        items.save(new KnowledgeItem(id, documentId, ItemType.DOMAIN, "营收口径", 1,
                now.minusSeconds(60), ItemStatus.ARCHIVED, List.of(), now));
    }

    /**
     * 保存一条早已过期的待处理标记。
     *
     * @param id 标记标识
     */
    private void saveOldFlag(String id) {
        Instant longAgo = Instant.now().minus(Duration.ofHours(48));
        flags.save(com.company.bj.agent.memorykb.factory.flag.KnowledgeFlag.pending(
                id, "agent-a", null,
                com.company.bj.agent.memorykb.factory.flag.IssueType.MISSING,
                "缺一条营收口径", null, longAgo));
    }
}
