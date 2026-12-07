package com.company.bj.agent.memorykb.factory.provenance;

import com.company.bj.agent.memorykb.factory.item.KnowledgeItem;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItemRepository;
import java.util.List;
import java.util.Optional;

/**
 * 溯源查询服务 —— 由知识条目反查它的信源出处。
 *
 * <p><b>为什么反查要独立成服务</b>：「这条知识哪来的」是审计与自查的高频问题。
 * 让调用方自己去翻 {@code KnowledgeItem.sourceRefs()} 会导致两件事：
 * 一是每个调用方都要重复写一遍空值判断，二是「没有溯源」这个情况
 * 容易被静默处理成一个空列表 —— 而空列表与「查错了」长得一模一样，
 * 无法区分。本服务把「无溯源」显式表达为一种可区分的结果。
 * <p><b>不新增表、不改写数据</b> —— 溯源引用本就随条目一起存，
 * 这里只提供查询视角。
 */
public class ProvenanceQueryService {

    /** 条目仓储。 */
    private final KnowledgeItemRepository items;

    /**
     * 构造溯源查询服务。
     *
     * @param items 条目仓储
     */
    public ProvenanceQueryService(KnowledgeItemRepository items) {
        this.items = items;
    }

    /**
     * 按条目标识反查其溯源出处。
     *
     * @param itemId 条目标识
     * @return 查询结果
     */
    public ProvenanceLookup lookupByItemId(String itemId) {
        Optional<KnowledgeItem> found = items.findById(itemId);
        if (found.isEmpty()) {
            return ProvenanceLookup.itemNotFound(itemId);
        }
        return describe(found.get());
    }

    /**
     * 按文档标识反查其溯源出处（取最新版本）。
     *
     * @param documentId 文档标识
     * @return 查询结果
     */
    public ProvenanceLookup lookupByDocumentId(String documentId) {
        Optional<KnowledgeItem> found = items.findLatestByDocumentId(documentId);
        if (found.isEmpty()) {
            return ProvenanceLookup.itemNotFound(documentId);
        }
        return describe(found.get());
    }

    /**
     * 把条目转成溯源查询结果。
     *
     * @param item 条目
     * @return 查询结果
     */
    private ProvenanceLookup describe(KnowledgeItem item) {
        if (item.sourceRefs().isEmpty()) {
            return ProvenanceLookup.withoutProvenance(item.id(), item.title());
        }
        return ProvenanceLookup.withProvenance(item.id(), item.title(),
                List.copyOf(item.sourceRefs()));
    }

    /**
     * 溯源查询结果。
     *
     * <p><b>三种结果显式区分</b>：条目不存在、条目存在但没有溯源、条目存在且有溯源。
     * 「查不到」和「查到了但没出处」是完全不同的两件事 ——
     * 混同会让「知识来源不可查」这个质量问题被当成「知识不存在」而漏掉。
     *
     * @param itemId     条目标识
     * @param title      条目标题
     * @param sourceRefs 溯源引用列表
     * @param itemFound  条目是否存在
     * @param hasProvenance 是否携带溯源
     */
    public record ProvenanceLookup(String itemId, String title, List<SourceRef> sourceRefs,
                                    boolean itemFound, boolean hasProvenance) {

        /**
         * 构造「条目不存在」的结果。
         *
         * @param itemId 条目标识
         * @return 查询结果
         */
        public static ProvenanceLookup itemNotFound(String itemId) {
            return new ProvenanceLookup(itemId, null, List.of(), false, false);
        }

        /**
         * 构造「条目存在但没有溯源」的结果。
         *
         * @param itemId 条目标识
         * @param title  条目标题
         * @return 查询结果
         */
        public static ProvenanceLookup withoutProvenance(String itemId, String title) {
            return new ProvenanceLookup(itemId, title, List.of(), true, false);
        }

        /**
         * 构造「条目存在且有溯源」的结果。
         *
         * @param itemId     条目标识
         * @param title      条目标题
         * @param sourceRefs 溯源引用
         * @return 查询结果
         */
        public static ProvenanceLookup withProvenance(String itemId, String title,
                                                       List<SourceRef> sourceRefs) {
            return new ProvenanceLookup(itemId, title, sourceRefs, true, true);
        }

        /**
         * 结果的可读说明。
         *
         * @return 说明文本
         */
        public String describe() {
            if (!itemFound) {
                return "知识条目 " + itemId + " 不存在。";
            }
            if (!hasProvenance) {
                return "知识条目 " + itemId + "（" + title + "）没有携带溯源引用 —— 无法确认它的出处。";
            }
            return "知识条目 " + itemId + "（" + title + "）的溯源："
                    + sourceRefs.stream().map(ref -> ref.sourceId() + "@" + ref.location())
                    .reduce((a, b) -> a + "、" + b).orElse("");
        }
    }
}
