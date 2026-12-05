package com.company.bj.agent.memorykb.factory.item;

import com.company.bj.agent.memorykb.factory.provenance.SourceRef;
import java.time.Instant;
import java.util.List;

/**
 * 一条知识条目的治理元数据。
 *
 * <p><b>只存治理信息，不存知识正文与向量</b> —— 正文与向量仍在向量库，
 * 两者通过 {@code documentId} 关联。职责分开：向量库管「找得到」，
 * 关系库管「信不信得过」。
 *
 * <p>版本、生效时间、溯源、状态这四项是整套知识治理的地基：
 * <ul>
 *   <li>{@code version} + {@code effectiveFrom} —— 解决「引用了旧版本」，
 *       回答正确不代表引用正确；</li>
 *   <li>{@code sourceRefs} —— 解决「这条知识哪来的」，
 *       没有溯源的知识条目等于没有出处的结论，没人敢用；</li>
 *   <li>{@code status} 三态 —— 解决「新旧知识混在一起」。</li>
 * </ul>
 *
 * @param id            条目标识
 * @param documentId    关联的向量库文档标识
 * @param type          条目类型
 * @param title         标题
 * @param version       版本号
 * @param effectiveFrom 生效时间
 * @param status        状态
 * @param sourceRefs    溯源引用
 * @param updatedAt     更新时间
 */
public record KnowledgeItem(
        String id,
        String documentId,
        ItemType type,
        String title,
        int version,
        Instant effectiveFrom,
        ItemStatus status,
        List<SourceRef> sourceRefs,
        Instant updatedAt) {

    /**
     * 构造一条草稿状态的条目。
     *
     * <p>策展首次写入的条目一律为草稿 —— 新生成的知识尚未被验证，
     * 直接生效会让未经确认的内容进入业务轨的检索结果。
     *
     * @param id            条目标识
     * @param documentId    关联文档标识
     * @param type          条目类型
     * @param title         标题
     * @param effectiveFrom 生效时间
     * @param sourceRefs    溯源引用
     * @param updatedAt     更新时间
     * @return 状态为草稿、版本为 1 的条目
     * @throws IllegalArgumentException 标识或标题为空时抛出
     */
    public static KnowledgeItem draft(String id, String documentId, ItemType type, String title,
                                      Instant effectiveFrom, List<SourceRef> sourceRefs,
                                      Instant updatedAt) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("item id must not be blank");
        }
        if (documentId == null || documentId.isBlank()) {
            throw new IllegalArgumentException("document id must not be blank");
        }
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("item title must not be blank");
        }
        return new KnowledgeItem(id, documentId, type, title, 1, effectiveFrom,
                ItemStatus.DRAFT, sourceRefs == null ? List.of() : List.copyOf(sourceRefs),
                updatedAt);
    }

    /**
     * 返回更新后的条目 —— 版本递增、生效时间刷新、溯源替换。
     *
     * @param newSourceRefs 新的溯源引用
     * @param newEffectiveFrom 新的生效时间
     * @param now 更新时间
     * @return 更新后的条目
     */
    public KnowledgeItem revised(List<SourceRef> newSourceRefs, Instant newEffectiveFrom, Instant now) {
        return new KnowledgeItem(id, documentId, type, title, version + 1, newEffectiveFrom,
                status, newSourceRefs == null ? List.of() : List.copyOf(newSourceRefs), now);
    }

    /**
     * 返回状态流转后的条目。
     *
     * @param newStatus 目标状态
     * @param now       更新时间
     * @return 状态已更新的条目
     */
    public KnowledgeItem withStatus(ItemStatus newStatus, Instant now) {
        return new KnowledgeItem(id, documentId, type, title, version, effectiveFrom,
                newStatus, sourceRefs, now);
    }
}
