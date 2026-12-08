package com.company.bj.agent.memorykb.factory.item;

import static org.assertj.core.api.Assertions.assertThat;

import com.company.bj.agent.memorykb.factory.domain.KnowledgeDomain;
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
 * 知识条目仓储测试。
 */
class JdbcKnowledgeItemRepositoryTest {

    /** 条目仓储。 */
    private JdbcKnowledgeItemRepository repository;

    /**
     * 每个用例前重建干净的表。
     */
    @BeforeEach
    void setUp() {
        DataSource dataSource = new SimpleDriverDataSource(new org.h2.Driver(),
            "jdbc:h2:mem:itemtest;DB_CLOSE_DELAY=-1", "sa", "");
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
     * 新写条目为草稿状态。
     */
    @Test
    @DisplayName("新写条目为草稿状态")
    void newItemIsDraft() {
        repository.save(KnowledgeItem.draft("i1", "doc1", ItemType.DOMAIN,
                "营收口径", Instant.now(), List.of(), Instant.now()));

        assertThat(repository.findById("i1").orElseThrow().status())
                .isEqualTo(ItemStatus.DRAFT);
    }

    /**
     * 条目携带版本与生效时间。
     */
    @Test
    @DisplayName("条目携带版本与生效时间")
    void itemCarriesVersionAndEffectiveFrom() {
        Instant effective = Instant.parse("2026-01-01T00:00:00Z");
        repository.save(KnowledgeItem.draft("i1", "doc1", ItemType.DOMAIN,
                "营收口径", effective, List.of(), Instant.now()));

        KnowledgeItem found = repository.findById("i1").orElseThrow();

        assertThat(found.version()).isEqualTo(1);
        assertThat(found.effectiveFrom()).isEqualTo(effective);
    }

    /**
     * 更新后版本号递增、生效时间刷新。
     *
     * <p>同一条目的新版本是<b>新的一条记录</b>（新 id、版本号 +1），
     * 旧版本保留 —— 归档不等于删除，历史版本必须可查回。
     */
    @Test
    @DisplayName("更新后版本号递增、生效时间刷新")
    void revisionIncrementsVersion() {
        Instant original = Instant.parse("2026-01-01T00:00:00Z");
        KnowledgeItem originalItem = KnowledgeItem.draft("i1", "doc1", ItemType.DOMAIN,
                "营收口径", original, List.of(), original);
        repository.save(originalItem);

        Instant revisedAt = Instant.parse("2026-02-01T00:00:00Z");
        KnowledgeItem revised = originalItem.revised(
                List.of(SourceRef.of("s1", "p.1", SourceAuthority.AUTHORITATIVE, revisedAt)),
                revisedAt, revisedAt);
        repository.save(new KnowledgeItem("i2", "doc1", revised.type(), revised.title(),
                revised.version(), revised.effectiveFrom(), revised.status(),
                revised.sourceRefs(), revised.updatedAt()));

        assertThat(repository.findById("i2").orElseThrow().version()).isEqualTo(2);
        assertThat(repository.findById("i2").orElseThrow().effectiveFrom()).isEqualTo(revisedAt);
        // 旧版本仍在，可按版本查回
        assertThat(repository.findAllVersions("doc1")).hasSize(2);
    }

    /**
     * 条目保留溯源引用，可反查出处。
     */
    @Test
    @DisplayName("条目保留溯源引用可反查出处")
    void itemKeepsSourceRefs() {
        Instant citedAt = Instant.parse("2026-01-01T00:00:00Z");
        repository.save(KnowledgeItem.draft("i1", "doc1", ItemType.DOMAIN, "营收口径",
                citedAt, List.of(SourceRef.of("policy-2026", "第 3 章",
                        SourceAuthority.AUTHORITATIVE, citedAt)), citedAt));

        List<SourceRef> refs = repository.findById("i1").orElseThrow().sourceRefs();

        assertThat(refs).hasSize(1);
        assertThat(refs.get(0).sourceId()).isEqualTo("policy-2026");
        assertThat(refs.get(0).location()).isEqualTo("第 3 章");
        assertThat(refs.get(0).authority()).isEqualTo(SourceAuthority.AUTHORITATIVE);
    }

    /**
     * 归档后不再参与检索，但仍可按版本查回。
     */
    @Test
    @DisplayName("归档后不再参与检索但仍可按版本查回")
    void archivedItemLeavesActiveQueryButStaysVersioned() {
        Instant now = Instant.now();
        KnowledgeItem item = KnowledgeItem.draft("i1", "doc1", ItemType.DOMAIN,
                "营收口径", now, List.of(), now);
        repository.save(item.withStatus(ItemStatus.ARCHIVED, now));

        assertThat(repository.findByStatus(ItemStatus.ACTIVE)).isEmpty();
        assertThat(repository.findByStatus(ItemStatus.ARCHIVED)).hasSize(1);
        assertThat(repository.findAllVersions("doc1")).hasSize(1);
    }

    /**
     * 按文档标识查全部历史版本，按版本号升序。
     */
    @Test
    @DisplayName("按文档标识查全部历史版本按版本号升序")
    void findAllVersionsOrdersByVersion() {
        Instant now = Instant.now();
        KnowledgeItem v1 = KnowledgeItem.draft("i1", "doc1", ItemType.DOMAIN, "v1", now, List.of(), now);
        repository.save(v1);
        KnowledgeItem v2 = v1.revised(List.of(), now, now);
        repository.save(new KnowledgeItem("i2", "doc1", ItemType.DOMAIN, "v2",
                v2.version(), now, ItemStatus.ARCHIVED, List.of(), now));

        List<KnowledgeItem> versions = repository.findAllVersions("doc1");

        assertThat(versions).hasSize(2);
        assertThat(versions.get(0).version()).isEqualTo(1);
        assertThat(versions.get(1).version()).isEqualTo(2);
    }

    /**
     * 条目按类型区分。
     */
    @Test
    @DisplayName("条目按类型区分")
    void itemKeepsType() {
        Instant now = Instant.now();
        repository.save(KnowledgeItem.draft("i1", "doc1", ItemType.SKILL, "生成报告", now, List.of(), now));
        repository.save(KnowledgeItem.draft("i2", "doc2", ItemType.DATA_GUIDE, "取数路径", now, List.of(), now));

        assertThat(repository.findById("i1").orElseThrow().type()).isEqualTo(ItemType.SKILL);
        assertThat(repository.findById("i2").orElseThrow().type()).isEqualTo(ItemType.DATA_GUIDE);
    }

    /**
     * 域字段持久化往返。
     */
    @Test
    @DisplayName("域字段持久化往返")
    void domainIdRoundTrips() {
        Instant now = Instant.now();
        repository.save(KnowledgeItem.draft("i1", "doc1", "sales", ItemType.DOMAIN,
                "销售口径", now, List.of(), now));

        assertThat(repository.findById("i1").orElseThrow().domainId()).isEqualTo("sales");
    }

    /**
     * 未指定域时回落为缺省域。
     */
    @Test
    @DisplayName("未指定域时回落为缺省域")
    void blankDomainFallsBackToDefault() {
        Instant now = Instant.now();
        repository.save(KnowledgeItem.draft("i1", "doc1", "  ", ItemType.DOMAIN,
                "营收口径", now, List.of(), now));

        assertThat(repository.findById("i1").orElseThrow().domainId())
                .isEqualTo(KnowledgeDomain.DEFAULT_DOMAIN_ID);
    }

    /**
     * 按域查询只返回该域条目 —— 缺省域不是公共域。
     */
    @Test
    @DisplayName("按域查询只返回该域条目")
    void findByDomainReturnsOnlyThatDomain() {
        Instant now = Instant.now();
        repository.save(KnowledgeItem.draft("i1", "doc1", "sales", ItemType.DOMAIN,
                "销售口径", now, List.of(), now));
        repository.save(KnowledgeItem.draft("i2", "doc2", "finance", ItemType.DOMAIN,
                "财务口径", now, List.of(), now));
        repository.save(KnowledgeItem.draft("i3", "doc3", ItemType.DOMAIN,
                "通用口径", now, List.of(), now));

        assertThat(repository.findByDomain("sales")).hasSize(1);
        assertThat(repository.findByDomain("finance")).hasSize(1);
        // 缺省域不是公共域 —— 它不吸收其他域的条目
        assertThat(repository.findByDomain(KnowledgeDomain.DEFAULT_DOMAIN_ID)).hasSize(1);
        assertThat(repository.findByDomain("unknown")).isEmpty();
    }
}
