package com.company.bj.agent.memorykb.factory.item;

import static org.assertj.core.api.Assertions.assertThat;

import com.company.bj.agent.memorykb.knowledge.model.RetrievedChunk;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 治理可见性测试。
 *
 * <p>验证阶段三规格「该条目参与业务轨的检索」与「旧条目不再参与业务轨的检索」：
 * 业务轨只应看到「已确认生效且当前在效」的知识。
 */
class GovernedKnowledgeVisibilityTest {

    /** 生效时刻之前的时刻 —— 用于构造在效条目。 */
    private static final Instant PAST = Instant.parse("2026-01-01T00:00:00Z");

    /** 生效时刻之后的时刻 —— 用于构造尚未生效的条目。 */
    private static final Instant FUTURE = Instant.parse("2027-01-01T00:00:00Z");

    /** 查询时刻 —— 落在两者之间。 */
    private static final Instant NOW = Instant.parse("2026-06-01T00:00:00Z");

    /**
     * 草稿条目对业务轨不可见 —— 还没人签字的内容不该进回答。
     */
    @Test
    @DisplayName("草稿条目对业务轨不可见")
    void draftIsNotVisible() {
        KnowledgeItemRepository items = new InMemoryItemRepository();
        items.save(item("i1", "doc1", ItemStatus.DRAFT, PAST));

        GovernedKnowledgeVisibility visibility =
                new GovernedKnowledgeVisibility(items, true);

        assertThat(visibility.visible(hits("doc1"))).isEmpty();
    }

    /**
     * 已生效且在效的条目可见。
     */
    @Test
    @DisplayName("已生效且在效的条目可见")
    void activeAndEffectiveIsVisible() {
        KnowledgeItemRepository items = new InMemoryItemRepository();
        items.save(item("i1", "doc1", ItemStatus.ACTIVE, PAST));

        GovernedKnowledgeVisibility visibility =
                new GovernedKnowledgeVisibility(items, true);

        assertThat(visibility.visible(hits("doc1"))).hasSize(1);
    }

    /**
     * 归档条目不可见 —— 已被新版本替代。
     */
    @Test
    @DisplayName("归档条目对业务轨不可见")
    void archivedIsNotVisible() {
        KnowledgeItemRepository items = new InMemoryItemRepository();
        items.save(item("i1", "doc1", ItemStatus.ARCHIVED, PAST));

        GovernedKnowledgeVisibility visibility =
                new GovernedKnowledgeVisibility(items, true);

        assertThat(visibility.visible(hits("doc1"))).isEmpty();
    }

    /**
     * 尚未生效的条目不可见。
     */
    @Test
    @DisplayName("尚未生效的条目对业务轨不可见")
    void notYetEffectiveIsNotVisible() {
        KnowledgeItemRepository items = new InMemoryItemRepository();
        items.save(item("i1", "doc1", ItemStatus.ACTIVE, FUTURE));

        GovernedKnowledgeVisibility visibility =
                new GovernedKnowledgeVisibility(items, true);

        assertThat(visibility.visible(hits("doc1"))).isEmpty();
    }

    /**
     * 治理侧一条在效条目都没有 —— 全部不可见。
     *
     * <p>这里不能「放行全部」：那会让草稿与归档条目重新漏进业务轨。
     */
    @Test
    @DisplayName("治理侧无在效条目时全部不可见")
    void emptyGovernanceHidesEverything() {
        KnowledgeItemRepository items = new InMemoryItemRepository();

        GovernedKnowledgeVisibility visibility =
                new GovernedKnowledgeVisibility(items, true);

        assertThat(visibility.visible(hits("doc1"))).isEmpty();
    }

    /**
     * 开关关闭时不过滤 —— 可快速回滚。
     */
    @Test
    @DisplayName("开关关闭时不过滤")
    void disabledFilterPassesEverything() {
        KnowledgeItemRepository items = new InMemoryItemRepository();
        items.save(item("i1", "doc1", ItemStatus.DRAFT, PAST));

        GovernedKnowledgeVisibility visibility =
                new GovernedKnowledgeVisibility(items, false);

        assertThat(visibility.enabled()).isFalse();
        assertThat(visibility.visible(hits("doc1"))).hasSize(1);
    }

    /**
     * 混合命中时只保留可见的那部分，顺序不变。
     */
    @Test
    @DisplayName("混合命中时只保留可见部分")
    void mixedHitsKeepVisibleOnesOnly() {
        KnowledgeItemRepository items = new InMemoryItemRepository();
        items.save(item("i1", "doc-visible", ItemStatus.ACTIVE, PAST));

        GovernedKnowledgeVisibility visibility =
                new GovernedKnowledgeVisibility(items, true);

        List<RetrievedChunk> result = visibility.visible(
                List.of(hit("doc-draft"), hit("doc-visible"), hit("doc-archived")));

        assertThat(result).hasSize(1);
        assertThat(result.get(0).chunkId()).isEqualTo("doc-visible#0");
    }

    /**
     * 文档标识取自元数据 —— 切片标识解析只是兜底。
     */
    @Test
    @DisplayName("文档标识优先取自元数据")
    void documentIdComesFromMetadataFirst() {
        KnowledgeItemRepository items = new InMemoryItemRepository();
        items.save(item("i1", "doc-real", ItemStatus.ACTIVE, PAST));

        GovernedKnowledgeVisibility visibility =
                new GovernedKnowledgeVisibility(items, true);

        RetrievedChunk chunk = new RetrievedChunk("chunky#0", "正文", 0.9,
                Map.of("document_id", "doc-real"));

        assertThat(visibility.visible(List.of(chunk))).hasSize(1);
    }

    /**
     * 构造一条命中切片。
     *
     * @param documentId 文档标识
     * @return 命中切片
     */
    private RetrievedChunk hit(String documentId) {
        return new RetrievedChunk(documentId + "#0", "正文", 0.9,
                Map.of("document_id", documentId));
    }

    /**
     * 构造一组命中切片。
     *
     * @param documentId 文档标识
     * @return 命中切片列表
     */
    private List<RetrievedChunk> hits(String documentId) {
        return List.of(hit(documentId));
    }

    /**
     * 构造一条条目。
     *
     * @param id           条目标识
     * @param documentId   文档标识
     * @param status       状态
     * @param effectiveFrom 生效时间
     * @return 条目
     */
    private KnowledgeItem item(String id, String documentId, ItemStatus status,
            Instant effectiveFrom) {
        return new KnowledgeItem(id, documentId, ItemType.DOMAIN, "标题", 1,
                effectiveFrom, status, List.of(), effectiveFrom);
    }

    /**
     * 内存条目仓储 —— 只实现本测试需要的部分。
     */
    private static final class InMemoryItemRepository implements KnowledgeItemRepository {

        /** 条目列表。 */
        private final java.util.List<KnowledgeItem> stored = new java.util.ArrayList<>();

        @Override
        public void save(KnowledgeItem item) {
            stored.add(item);
        }

        @Override
        public void update(KnowledgeItem item) {
            for (int i = 0; i < stored.size(); i++) {
                if (stored.get(i).id().equals(item.id())) {
                    stored.set(i, item);
                    return;
                }
            }
            stored.add(item);
        }

        @Override
        public java.util.Optional<KnowledgeItem> findById(String id) {
            return stored.stream().filter(i -> i.id().equals(id)).findFirst();
        }

        @Override
        public java.util.Optional<KnowledgeItem> findLatestByDocumentId(String documentId) {
            return stored.stream().filter(i -> i.documentId().equals(documentId)).findFirst();
        }

        @Override
        public List<KnowledgeItem> findByStatus(ItemStatus status) {
            return stored.stream().filter(i -> i.status() == status).toList();
        }

        @Override
        public List<KnowledgeItem> findAllVersions(String documentId) {
            return stored.stream().filter(i -> i.documentId().equals(documentId)).toList();
        }

        @Override
        public List<KnowledgeItem> findEffectiveAt(Instant at) {
            return stored.stream().filter(i -> !i.effectiveFrom().isAfter(at)).toList();
        }

        @Override
        public List<KnowledgeItem> findAll() {
            return List.copyOf(stored);
        }
    }
}
