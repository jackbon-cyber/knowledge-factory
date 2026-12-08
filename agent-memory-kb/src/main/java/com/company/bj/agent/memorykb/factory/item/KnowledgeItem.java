package com.company.bj.agent.memorykb.factory.item;

import com.company.bj.agent.memorykb.factory.domain.KnowledgeDomain;
import com.company.bj.agent.memorykb.factory.provenance.SourceRef;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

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
 * @param domainId      业务域标识 —— 条目的归属边界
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
        String domainId,
        ItemType type,
        String title,
        int version,
        Instant effectiveFrom,
        ItemStatus status,
        List<SourceRef> sourceRefs,
        Instant updatedAt) {

    /**
     * 构造一条条目 —— 归入缺省业务域。
     *
     * <p><b>为什么保留这个重载</b>：记录的主构造器带域标识，
     * 但既有调用方（测试替身、单域部署的写入路径）不需要关心域。
     * 保留重载让它们<b>不必改动</b> —— 向后兼容不该以「所有调用点都要改」
     * 的形式实现。
     *
     * @param id            条目标识
     * @param documentId    关联文档标识
     * @param type          条目类型
     * @param title         标题
     * @param version       版本号
     * @param effectiveFrom 生效时间
     * @param status        状态
     * @param sourceRefs    溯源引用
     * @param updatedAt     更新时间
     */
    public KnowledgeItem(String id, String documentId, ItemType type, String title, int version,
                         Instant effectiveFrom, ItemStatus status, List<SourceRef> sourceRefs,
                         Instant updatedAt) {
        this(id, documentId, KnowledgeDomain.DEFAULT_DOMAIN_ID, type, title, version,
                effectiveFrom, status, sourceRefs, updatedAt);
    }

    /**
     * 构造一条草稿状态的条目 —— 归入缺省业务域。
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
        return draft(id, documentId, KnowledgeDomain.DEFAULT_DOMAIN_ID, type, title,
                effectiveFrom, sourceRefs, updatedAt);
    }

    /**
     * 构造一条草稿状态的条目 —— 指定业务域。
     *
     * @param id            条目标识
     * @param documentId    关联文档标识
     * @param domainId      业务域标识，空白时回落为缺省域
     * @param type          条目类型
     * @param title         标题
     * @param effectiveFrom 生效时间
     * @param sourceRefs    溯源引用
     * @param updatedAt     更新时间
     * @return 状态为草稿、版本为 1 的条目
     * @throws IllegalArgumentException 标识或标题为空时抛出
     */
    public static KnowledgeItem draft(String id, String documentId, String domainId,
                                      ItemType type, String title,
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
        return new KnowledgeItem(id, documentId, KnowledgeDomain.normalize(domainId), type,
                title, 1, effectiveFrom, ItemStatus.DRAFT,
                sourceRefs == null ? List.of() : List.copyOf(sourceRefs), updatedAt);
    }

    /**
     * 返回更新后的条目 —— 版本递增、生效时间刷新、溯源替换。
     *
     * <p><b>新版本是一条新记录，标识不同</b>：版本治理要求「一个文档的多个版本」
     * 能被<b>同时</b>查回（{@code findAllVersions} 按 {@code documentId} 聚全部版本行），
     * 若新版本沿用旧标识，后写入的那行会覆盖前一行 —— 历史版本当场消失。
     * 因此本方法生成新的条目标识，{@code documentId} 保持不变。
     *
     * @param newSourceRefs 新的溯源引用
     * @param newEffectiveFrom 新的生效时间
     * @param now 更新时间
     * @return 更新后的条目
     */
    public KnowledgeItem revised(List<SourceRef> newSourceRefs, Instant newEffectiveFrom, Instant now) {
        return new KnowledgeItem(UUID.randomUUID().toString(), documentId, domainId, type, title,
                version + 1, newEffectiveFrom, status,
                newSourceRefs == null ? List.of() : List.copyOf(newSourceRefs), now);
    }

    /**
     * 返回状态流转后的条目。
     *
     * @param newStatus 目标状态
     * @param now       更新时间
     * @return 状态已更新的条目
     */
    public KnowledgeItem withStatus(ItemStatus newStatus, Instant now) {
        return new KnowledgeItem(id, documentId, domainId, type, title, version, effectiveFrom,
                newStatus, sourceRefs, now);
    }

    /**
     * 转为生效 —— 草稿经人工确认后的状态。
     *
     * <p><b>「确认」落在审核闸门上</b>：策展产出待审核方案，
     * 人批准那一刻就是「确认可用」的时刻（见阶段三 design.md D11）。
     * 因此本方法<b>不</b>自己判断是否该生效，只负责状态迁移本身 ——
     * 判断权在闸门，迁移权在这里，两者不混。
     *
     * <p>已生效或已归档的条目再调用本方法<b>不改变状态</b>：
     * 归档的条目不该被重新激活 —— 它的版本已被替代，
     * 重新生效会让「当时在效的是什么」这个问题再次答错。
     *
     * @param now 更新时间
     * @return 状态为生效的条目
     */
    public KnowledgeItem activated(Instant now) {
        if (status == ItemStatus.ARCHIVED) {
            return this;
        }
        return withStatus(ItemStatus.ACTIVE, now);
    }

    /**
     * 转为归档 —— 被新版本替代后旧条目的状态。
     *
     * <p><b>归档不等于删除</b>：原始记录全部保留，
     * 仍可按版本与生效时间查回（见 ADR-001 D2）。
     *
     * <p>已归档的条目再调用本方法<b>不改变状态</b> ——
     * 重复归档无意义，且会刷新更新时间、掩盖真实状态流转时刻。
     *
     * @param now 更新时间
     * @return 状态为归档的条目
     */
    public KnowledgeItem archived(Instant now) {
        if (status == ItemStatus.ARCHIVED) {
            return this;
        }
        return withStatus(ItemStatus.ARCHIVED, now);
    }
}
