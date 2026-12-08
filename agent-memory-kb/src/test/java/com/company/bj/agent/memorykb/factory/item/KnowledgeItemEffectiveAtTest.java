package com.company.bj.agent.memorykb.factory.item;

import static org.assertj.core.api.Assertions.assertThat;

import com.company.bj.agent.memorykb.factory.GovernanceJson;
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
 * 生效时间过滤检索的测试。
 *
 * <p><b>重点验证「在效的那一版」而非「生效时间不晚于该时刻」</b> ——
 * 这两者的差别正是阶段三要解决的问题：一个条目的 v1（生效于 1 月）
 * 与 v2（生效于 3 月），在查 2 月时只应命中 v1。
 */
class KnowledgeItemEffectiveAtTest {

    /** 仓储。 */
    private KnowledgeItemRepository items;

    /** 文档标识。 */
    private static final String DOCUMENT_ID = "kf-doc-1";

    /**
     * 每个用例前重建干净的表。
     */
    @BeforeEach
    void setUp() {
        DataSource dataSource = new SimpleDriverDataSource(new org.h2.Driver(),
                "jdbc:h2:mem:effective;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP TABLE IF EXISTS kb_knowledge_item");
        jdbc.execute("""
            CREATE TABLE kb_knowledge_item (
                id VARCHAR(36) PRIMARY KEY, document_id VARCHAR(128) NOT NULL,
                domain_id VARCHAR(64) NOT NULL DEFAULT 'default',
                type VARCHAR(16) NOT NULL, title VARCHAR(256) NOT NULL, version INT NOT NULL,
                effective_from TIMESTAMP NOT NULL, status VARCHAR(16) NOT NULL,
                source_refs CLOB, updated_at TIMESTAMP NOT NULL)""");
        items = new JdbcKnowledgeItemRepository(dataSource, GovernanceJson.newMapper());
    }

    /**
     * 构造一条条目。
     *
     * @param id             条目标识
     * @param version        版本号
     * @param effectiveFrom  生效时间
     * @param status         状态
     * @return 条目
     */
    private KnowledgeItem item(String id, int version, Instant effectiveFrom, ItemStatus status) {
        List<SourceRef> refs = List.of(SourceRef.of("policy-2026", "第 1 节",
                SourceAuthority.AUTHORITATIVE, effectiveFrom));
        return new KnowledgeItem(id, DOCUMENT_ID, ItemType.DOMAIN, "营收口径",
                version, effectiveFrom, status, refs, effectiveFrom);
    }

    /**
     * 查 2 月只命中 v1，不命中 3 月生效的 v2。
     */
    @Test
    @DisplayName("按生效时间过滤只返回该时刻在效的那一版")
    void effectiveAtReturnsOnlyTheVersionInForce() {
        Instant january = Instant.parse("2026-01-01T00:00:00Z");
        Instant march = Instant.parse("2026-03-01T00:00:00Z");
        items.save(item("i1", 1, january, ItemStatus.ARCHIVED));
        items.save(item("i2", 2, march, ItemStatus.ACTIVE));

        Instant february = Instant.parse("2026-02-01T00:00:00Z");
        List<KnowledgeItem> found = items.findEffectiveAt(february);

        assertThat(found).hasSize(1);
        assertThat(found.get(0).id()).isEqualTo("i1");
        assertThat(found.get(0).version()).isEqualTo(1);
    }

    /**
     * 尚未生效的条目不出现在结果中。
     */
    @Test
    @DisplayName("尚未生效的条目不出现在结果中")
    void futureVersionIsExcluded() {
        Instant january = Instant.parse("2026-01-01T00:00:00Z");
        Instant march = Instant.parse("2026-03-01T00:00:00Z");
        items.save(item("i1", 1, january, ItemStatus.ACTIVE));
        items.save(item("i2", 2, march, ItemStatus.ACTIVE));

        Instant february = Instant.parse("2026-02-01T00:00:00Z");
        List<KnowledgeItem> found = items.findEffectiveAt(february);

        assertThat(found).hasSize(1);
        assertThat(found.get(0).version()).isEqualTo(1);
    }

    /**
     * 无任何生效版本时返回空列表 —— 不抛异常。
     */
    @Test
    @DisplayName("无生效版本时返回空结果")
    void noEffectiveVersionYieldsEmptyList() {
        Instant march = Instant.parse("2026-03-01T00:00:00Z");
        items.save(item("i1", 1, march, ItemStatus.ACTIVE));

        Instant february = Instant.parse("2026-02-01T00:00:00Z");
        List<KnowledgeItem> found = items.findEffectiveAt(february);

        assertThat(found).isEmpty();
    }

    /**
     * 按状态过滤生效版本。
     */
    @Test
    @DisplayName("按生效时间与状态联合过滤")
    void effectiveAtWithStatusFiltersByStatus() {
        Instant january = Instant.parse("2026-01-01T00:00:00Z");
        items.save(item("i1", 1, january, ItemStatus.ARCHIVED));

        List<KnowledgeItem> archived = items.findEffectiveAt(january, ItemStatus.ARCHIVED);
        List<KnowledgeItem> active = items.findEffectiveAt(january, ItemStatus.ACTIVE);

        assertThat(archived).hasSize(1);
        assertThat(active).isEmpty();
    }

    /**
     * 多个文档各自返回自己在效的那一版。
     */
    @Test
    @DisplayName("多个文档各自返回在效版本")
    void multipleDocumentsEachReturnTheirOwnEffectiveVersion() {
        Instant january = Instant.parse("2026-01-01T00:00:00Z");
        Instant march = Instant.parse("2026-03-01T00:00:00Z");
        items.save(item("i1", 1, january, ItemStatus.ARCHIVED));
        items.save(item("i2", 2, march, ItemStatus.ACTIVE));
        items.save(new KnowledgeItem("i3", "kf-doc-2", ItemType.DOMAIN, "退款口径",
                1, january, ItemStatus.ACTIVE, List.of(), january));

        Instant february = Instant.parse("2026-02-01T00:00:00Z");
        List<KnowledgeItem> found = items.findEffectiveAt(february);

        assertThat(found).hasSize(2);
        assertThat(found).extracting(KnowledgeItem::documentId)
                .containsExactlyInAnyOrder(DOCUMENT_ID, "kf-doc-2");
    }
}
