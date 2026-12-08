package com.company.bj.agent.memorykb.factory.item;

import static org.assertj.core.api.Assertions.assertThat;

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
 * 知识条目状态机测试。
 *
 * <p>验证阶段三规格「知识条目状态三态完整流转」的三态可达性：
 * 草稿 → 生效 → 归档，以及归档不等于删除。
 */
class KnowledgeItemStateMachineTest {

    /** 条目仓储。 */
    private JdbcKnowledgeItemRepository repository;

    /**
     * 每个用例前重建干净的表。
     */
    @BeforeEach
    void setUp() {
        DataSource dataSource = new SimpleDriverDataSource(new org.h2.Driver(),
                "jdbc:h2:mem:statemachine;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP TABLE IF EXISTS kb_knowledge_item");
        jdbc.execute("""
            CREATE TABLE kb_knowledge_item (
                id VARCHAR(36) PRIMARY KEY,
                document_id VARCHAR(128) NOT NULL,
                domain_id VARCHAR(64) NOT NULL DEFAULT 'default',
                type VARCHAR(16) NOT NULL,
                title VARCHAR(256) NOT NULL,
                version INT NOT NULL,
                effective_from TIMESTAMP NOT NULL,
                status VARCHAR(16) NOT NULL,
                source_refs CLOB,
                updated_at TIMESTAMP NOT NULL
            )""");
        repository = new JdbcKnowledgeItemRepository(dataSource, new ObjectMapper());
    }

    /**
     * 草稿经确认转生效 —— 生效时间与版本不变，只改状态。
     */
    @Test
    @DisplayName("草稿经确认转生效")
    void draftBecomesActive() {
        Instant now = Instant.now();
        KnowledgeItem draft = KnowledgeItem.draft("i1", "doc1", ItemType.DOMAIN,
                "营收口径", now, List.of(), now);
        repository.save(draft);

        KnowledgeItem activated = draft.activated(now);

        assertThat(activated.status()).isEqualTo(ItemStatus.ACTIVE);
        assertThat(activated.version()).isEqualTo(draft.version());
        assertThat(activated.effectiveFrom()).isEqualTo(draft.effectiveFrom());
    }

    /**
     * 生效条目被替代后转归档 —— 溯源与版本保留。
     */
    @Test
    @DisplayName("生效条目被替代后转归档")
    void activeBecomesArchived() {
        Instant now = Instant.now();
        List<SourceRef> refs = List.of(SourceRef.of("policy-2026", "第 3 章",
                SourceAuthority.AUTHORITATIVE, now));
        KnowledgeItem active = KnowledgeItem.draft("i1", "doc1", ItemType.DOMAIN,
                "营收口径", now, refs, now).activated(now);
        repository.save(active);

        KnowledgeItem archived = active.archived(now);

        assertThat(archived.status()).isEqualTo(ItemStatus.ARCHIVED);
        assertThat(archived.sourceRefs()).hasSize(1);
        assertThat(archived.version()).isEqualTo(active.version());
    }

    /**
     * 归档不等于删除 —— 归档条目仍可按版本查回。
     */
    @Test
    @DisplayName("归档条目仍可按版本查回")
    void archivedItemIsStillQueryableByVersion() {
        Instant now = Instant.now();
        KnowledgeItem item = KnowledgeItem.draft("i1", "doc1", ItemType.DOMAIN,
                "营收口径", now, List.of(), now);
        repository.save(item);
        repository.update(item.archived(now));

        assertThat(repository.findAllVersions("doc1")).hasSize(1);
        assertThat(repository.findByStatus(ItemStatus.ARCHIVED)).hasSize(1);
        assertThat(repository.findByStatus(ItemStatus.ACTIVE)).isEmpty();
    }

    /**
     * 归档的条目不该被重新激活 —— 它的版本已被替代。
     */
    @Test
    @DisplayName("归档条目不会被重新激活")
    void archivedItemIsNotRevived() {
        Instant now = Instant.now();
        KnowledgeItem archived = KnowledgeItem.draft("i1", "doc1", ItemType.DOMAIN,
                "营收口径", now, List.of(), now).archived(now);

        assertThat(archived.activated(now).status()).isEqualTo(ItemStatus.ARCHIVED);
    }

    /**
     * 重复归档不改变状态 —— 避免刷新更新时间掩盖真实流转时刻。
     */
    @Test
    @DisplayName("重复归档不改变状态")
    void repeatedArchiveKeepsStatus() {
        Instant now = Instant.now();
        KnowledgeItem archived = KnowledgeItem.draft("i1", "doc1", ItemType.DOMAIN,
                "营收口径", now, List.of(), now).archived(now);

        KnowledgeItem again = archived.archived(now.plusSeconds(60));

        assertThat(again.status()).isEqualTo(ItemStatus.ARCHIVED);
        assertThat(again.updatedAt()).isEqualTo(archived.updatedAt());
    }

    /**
     * 新版本是独立记录 —— 标识不同，文档标识相同。
     *
     * <p>否则「按文档标识查全部历史版本」只能查到一行，
     * 历史版本当场消失，版本治理无从谈起。
     */
    @Test
    @DisplayName("新版本是独立记录且文档标识不变")
    void revisionIsSeparateRecordWithSameDocumentId() {
        Instant now = Instant.now();
        KnowledgeItem v1 = KnowledgeItem.draft("i1", "doc1", ItemType.DOMAIN,
                "营收口径", now, List.of(), now);

        KnowledgeItem v2 = v1.revised(List.of(), now, now);

        assertThat(v2.id()).isNotEqualTo(v1.id());
        assertThat(v2.documentId()).isEqualTo(v1.documentId());
        assertThat(v2.version()).isEqualTo(2);
    }

    /**
     * 仓储的更新能力 —— 改状态后能被按状态查到。
     */
    @Test
    @DisplayName("仓储更新能改写已存在条目的状态")
    void repositoryUpdateRewritesStatus() {
        Instant now = Instant.now();
        KnowledgeItem item = KnowledgeItem.draft("i1", "doc1", ItemType.DOMAIN,
                "营收口径", now, List.of(), now);
        repository.save(item);

        repository.update(item.activated(now));

        assertThat(repository.findByStatus(ItemStatus.ACTIVE)).hasSize(1);
        assertThat(repository.findByStatus(ItemStatus.DRAFT)).isEmpty();
        assertThat(repository.findById("i1").orElseThrow().status())
                .isEqualTo(ItemStatus.ACTIVE);
    }
}
