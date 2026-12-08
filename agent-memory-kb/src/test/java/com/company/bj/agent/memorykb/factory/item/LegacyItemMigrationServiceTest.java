package com.company.bj.agent.memorykb.factory.item;

import static org.assertj.core.api.Assertions.assertThat;

import com.company.bj.agent.memorykb.factory.approval.CurationProposal;
import com.company.bj.agent.memorykb.factory.approval.CurationProposalRepository;
import com.company.bj.agent.memorykb.factory.approval.JdbcCurationProposalRepository;
import com.company.bj.agent.memorykb.factory.approval.PlanStatus;
import com.company.bj.agent.memorykb.factory.flag.IssueType;
import com.company.bj.agent.memorykb.factory.flag.JdbcKnowledgeFlagRepository;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlag;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlagRepository;
import com.company.bj.agent.memorykb.factory.provenance.SourceAuthority;
import com.company.bj.agent.memorykb.factory.provenance.SourceRef;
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
 * 存量条目迁移服务测试。
 *
 * <p>迁移判据是<b>宁可漏迁不可错迁</b> ——
 * 把没人审过的草稿迁成生效，等于绕过审核闸门；
 * 把同文档的旧版本重复迁成生效，等于版本链错乱。
 * 这两类错误都必须被测试钉住。
 */
class LegacyItemMigrationServiceTest {

    /** 知识主题 —— 同时是标记描述与文档标识的派生来源。 */
    private static final String TOPIC = "营收口径按到账口径统计";

    /** 数据源。 */
    private DataSource dataSource;

    /** 条目仓储。 */
    private KnowledgeItemRepository items;

    /** 标记仓储。 */
    private KnowledgeFlagRepository flags;

    /** 方案仓储。 */
    private CurationProposalRepository proposals;

    /** 迁移服务。 */
    private LegacyItemMigrationService migration;

    /**
     * 每个用例前重建干净的表与依赖。
     */
    @BeforeEach
    void setUp() {
        dataSource = new SimpleDriverDataSource(new org.h2.Driver(),
                "jdbc:h2:mem:legacymigration;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP TABLE IF EXISTS kb_curation_plan");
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
        proposals = new JdbcCurationProposalRepository(dataSource);
        migration = new LegacyItemMigrationService(items, flags, proposals);
    }

    /**
     * 有人审过并写入成功的条目被迁为生效。
     */
    @Test
    @DisplayName("已审核通过的草稿条目被迁为生效")
    void reviewedDraftBecomesActive() {
        saveFlag("f1", TOPIC);
        saveWrittenProposal("p1", "f1");
        saveDraftItem("i1", KnowledgeDocumentId.of(TOPIC));

        LegacyItemMigrationService.MigrationReport report = migration.migrate(Instant.now());

        assertThat(report.migratedIds()).containsExactly("i1");
        assertThat(items.findByStatus(ItemStatus.ACTIVE)).hasSize(1);
        assertThat(items.findByStatus(ItemStatus.DRAFT)).isEmpty();
    }

    /**
     * 没人审过的草稿不被迁出 —— 保守默认。
     */
    @Test
    @DisplayName("没人审过的草稿不被迁出")
    void unreviewedDraftStaysDraft() {
        saveDraftItem("i1", KnowledgeDocumentId.of(TOPIC));

        LegacyItemMigrationService.MigrationReport report = migration.migrate(Instant.now());

        assertThat(report.migratedIds()).isEmpty();
        assertThat(items.findByStatus(ItemStatus.ACTIVE)).isEmpty();
        assertThat(items.findByStatus(ItemStatus.DRAFT)).hasSize(1);
    }

    /**
     * 审核闸门关闭过的部署：显式选择激进模式后一并迁出。
     */
    @Test
    @DisplayName("激进模式把无审核方案的草稿也迁出")
    void includeUnreviewedMigratesAllDrafts() {
        saveDraftItem("i1", KnowledgeDocumentId.of(TOPIC));

        LegacyItemMigrationService.MigrationReport report = migration.migrate(Instant.now(),
                LegacyItemMigrationService.Mode.INCLUDE_UNREVIEWED);

        assertThat(report.migratedIds()).containsExactly("i1");
        assertThat(items.findByStatus(ItemStatus.ACTIVE)).hasSize(1);
    }

    /**
     * 同一文档已有生效版本时不再迁出旧版本 —— 版本链不能错乱。
     */
    @Test
    @DisplayName("已有生效版本的文档不再迁出旧版本")
    void documentWithActiveVersionIsSkipped() {
        String documentId = KnowledgeDocumentId.of(TOPIC);
        saveFlag("f1", TOPIC);
        saveWrittenProposal("p1", "f1");
        saveDraftItem("i-old", documentId);
        saveDraftItem("i-new", documentId);

        // 先让 i-old 生效
        items.update(items.findById("i-old").orElseThrow().activated(Instant.now()));

        LegacyItemMigrationService.MigrationReport report = migration.migrate(Instant.now(),
                LegacyItemMigrationService.Mode.INCLUDE_UNREVIEWED);

        // i-new 不该被迁出 —— 同一文档只能有一个生效版本
        assertThat(report.migratedIds()).isEmpty();
        assertThat(report.skippedDocumentIds()).containsExactly(documentId);
        assertThat(items.findByStatus(ItemStatus.ACTIVE)).hasSize(1);
    }

    /**
     * 迁移幂等 —— 重复执行不会重复迁移。
     */
    @Test
    @DisplayName("重复执行迁移是幂等的")
    void repeatedMigrationIsIdempotent() {
        saveFlag("f1", TOPIC);
        saveWrittenProposal("p1", "f1");
        saveDraftItem("i1", KnowledgeDocumentId.of(TOPIC));

        migration.migrate(Instant.now());
        LegacyItemMigrationService.MigrationReport second = migration.migrate(Instant.now());

        assertThat(second.migratedIds()).isEmpty();
        assertThat(items.findByStatus(ItemStatus.ACTIVE)).hasSize(1);
    }

    /**
     * 预览不改数据 —— 批量改状态之前必须先看得见。
     */
    @Test
    @DisplayName("迁移预览不改任何数据")
    void previewDoesNotChangeData() {
        saveFlag("f1", TOPIC);
        saveWrittenProposal("p1", "f1");
        saveDraftItem("i1", KnowledgeDocumentId.of(TOPIC));

        LegacyItemMigrationService.MigrationPreview preview = migration.preview(
                LegacyItemMigrationService.Mode.REVIEWED_ONLY);

        assertThat(preview.toMigrate()).hasSize(1);
        assertThat(preview.draftCount()).isEqualTo(1);
        assertThat(preview.activeCount()).isZero();
        // 关键断言：预览是只读的
        assertThat(items.findByStatus(ItemStatus.ACTIVE)).isEmpty();
        assertThat(items.findByStatus(ItemStatus.DRAFT)).hasSize(1);
    }

    /**
     * 非缺省域的条目同样能被迁出 —— 文档标识的派生必须带上域，
     * 否则「已审核通过」的判据永远匹配不上非缺省域的条目。
     */
    @Test
    @DisplayName("非缺省域的已审核草稿也能被迁出")
    void reviewedDraftInNonDefaultDomainIsMigrated() {
        saveFlag("f1", "sales", TOPIC);
        saveWrittenProposal("p1", "f1");
        saveDraftItem("i1", KnowledgeDocumentId.of("sales", TOPIC));

        LegacyItemMigrationService.MigrationReport report = migration.migrate(Instant.now());

        assertThat(report.migratedIds()).containsExactly("i1");
        assertThat(items.findByStatus(ItemStatus.ACTIVE)).hasSize(1);
    }

    /**
     * 缺省域的存量条目文档标识不变 —— 回填不产生版本链断裂。
     */
    @Test
    @DisplayName("缺省域的存量条目文档标识保持不变")
    void defaultDomainDocumentIdIsUnchanged() {
        assertThat(KnowledgeDocumentId.of(null, TOPIC)).isEqualTo(KnowledgeDocumentId.of(TOPIC));
        assertThat(KnowledgeDocumentId.of("default", TOPIC)).isEqualTo(KnowledgeDocumentId.of(TOPIC));
    }

    /**
     * 保存一条待处理标记。
     *
     * @param id          标记标识
     * @param description 标记描述 —— 兼作知识主题
     */
    private void saveFlag(String id, String description) {
        flags.save(KnowledgeFlag.pending(id, "agent-a", null, IssueType.MISSING,
                description, null, Instant.now()));
    }

    /**
     * 保存一条属于指定业务域的待处理标记。
     *
     * @param id          标记标识
     * @param domainId    业务域标识
     * @param description 标记描述 —— 兼作知识主题
     */
    private void saveFlag(String id, String domainId, String description) {
        flags.save(KnowledgeFlag.pending(id, "agent-a", domainId, null, IssueType.MISSING,
                description, null, Instant.now()));
    }

    /**
     * 保存一条「已写入」的方案 —— 即人批准过且写入成功。
     *
     * @param proposalId 方案标识
     * @param flagId     参与标记标识
     */
    private void saveWrittenProposal(String proposalId, String flagId) {
        CurationProposal proposal = CurationProposal.pendingReview(proposalId, flagId, "营收口径",
                "营收按到账口径统计", "policy-2026", null, Instant.now(), List.of(flagId))
                .markWritten(Instant.now());
        proposals.save(proposal);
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
                now, ItemStatus.DRAFT, List.of(SourceRef.of("policy-2026", "第 3 章",
                SourceAuthority.AUTHORITATIVE, now)), now));
    }
}
