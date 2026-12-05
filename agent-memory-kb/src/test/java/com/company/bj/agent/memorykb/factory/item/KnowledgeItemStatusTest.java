package com.company.bj.agent.memorykb.factory.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.company.bj.agent.memorykb.factory.provenance.SourceAuthority;
import com.company.bj.agent.memorykb.factory.provenance.SourceRef;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 知识条目状态流转测试。
 *
 * <p>三态管理解决「新旧知识混在一起」：
 * 草稿 → 生效 → 归档，归档不等于删除。
 */
class KnowledgeItemStatusTest {

    /**
     * 新写条目为草稿 —— 新生成的知识尚未被验证，不该直接进业务轨检索。
     */
    @Test
    @DisplayName("新写条目为草稿")
    void newItemIsDraft() {
        KnowledgeItem item = KnowledgeItem.draft("i1", "doc1", ItemType.DOMAIN,
                "营收口径", Instant.now(), List.of(), Instant.now());

        assertThat(item.status()).isEqualTo(ItemStatus.DRAFT);
        assertThat(item.version()).isEqualTo(1);
    }

    /**
     * 草稿可转为生效。
     */
    @Test
    @DisplayName("草稿可转为生效")
    void draftCanBecomeActive() {
        Instant now = Instant.now();
        KnowledgeItem item = KnowledgeItem.draft("i1", "doc1", ItemType.DOMAIN,
                "营收口径", now, List.of(), now);

        KnowledgeItem active = item.withStatus(ItemStatus.ACTIVE, now);

        assertThat(active.status()).isEqualTo(ItemStatus.ACTIVE);
        assertThat(active.id()).isEqualTo(item.id());
        assertThat(active.version()).isEqualTo(item.version());
    }

    /**
     * 条目可被归档 —— 归档后不参与业务轨检索，但版本记录保留。
     */
    @Test
    @DisplayName("条目被替代后归档")
    void activeCanBeArchived() {
        Instant now = Instant.now();
        KnowledgeItem item = KnowledgeItem.draft("i1", "doc1", ItemType.DOMAIN,
                "营收口径", now, List.of(), now).withStatus(ItemStatus.ACTIVE, now);

        KnowledgeItem archived = item.withStatus(ItemStatus.ARCHIVED, now);

        assertThat(archived.status()).isEqualTo(ItemStatus.ARCHIVED);
        assertThat(archived.sourceRefs()).isEqualTo(item.sourceRefs());
    }

    /**
     * 归档不等于删除 —— 溯源引用仍可查回。
     */
    @Test
    @DisplayName("归档条目仍保留溯源引用可查回")
    void archivedItemKeepsSourceRefs() {
        Instant citedAt = Instant.now();
        KnowledgeItem item = KnowledgeItem.draft("i1", "doc1", ItemType.DOMAIN, "营收口径",
                citedAt, List.of(SourceRef.of("policy-2026", "第 3 章",
                        SourceAuthority.AUTHORITATIVE, citedAt)), citedAt);

        KnowledgeItem archived = item.withStatus(ItemStatus.ARCHIVED, citedAt);

        assertThat(archived.sourceRefs()).hasSize(1);
        assertThat(archived.sourceRefs().get(0).sourceId()).isEqualTo("policy-2026");
    }

    /**
     * 缺少标识或标题的条目被拒绝。
     */
    @Test
    @DisplayName("缺少标识或标题的条目被拒绝")
    void blankIdentityRejected() {
        assertThatThrownBy(() -> KnowledgeItem.draft("  ", "doc1", ItemType.DOMAIN,
                "营收口径", Instant.now(), List.of(), Instant.now()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> KnowledgeItem.draft("i1", "doc1", ItemType.DOMAIN,
                "  ", Instant.now(), List.of(), Instant.now()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /**
     * 状态取值解析严格 —— 非法取值被拒绝。
     */
    @Test
    @DisplayName("状态取值解析严格")
    void statusParsingIsStrict() {
        assertThat(ItemStatus.parse("ACTIVE")).isEqualTo(ItemStatus.ACTIVE);
        assertThat(ItemStatus.parse("archived")).isEqualTo(ItemStatus.ARCHIVED);
        assertThatThrownBy(() -> ItemStatus.parse("PUBLISHED"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
