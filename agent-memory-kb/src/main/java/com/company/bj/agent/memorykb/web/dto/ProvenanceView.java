package com.company.bj.agent.memorykb.web.dto;

import java.util.List;

/**
 * 溯源反查的展示体。
 *
 * <p><b>三种结果显式区分</b>：条目不存在、条目存在但无溯源、条目存在且有溯源。
 * 「查不到」与「查到了但没出处」是两件事，混同会让「知识来源不可查」
 * 这个质量问题被当成「知识不存在」而漏掉。
 *
 * @param itemId      条目标识
 * @param title       条目标题，条目不存在时为 {@code null}
 * @param itemFound   条目是否存在
 * @param hasProvenance 是否携带溯源
 * @param sourceRefs  溯源引用摘要
 */
public record ProvenanceView(
        String itemId,
        String title,
        boolean itemFound,
        boolean hasProvenance,
        List<String> sourceRefs) {

    /**
     * 把溯源查询结果转成展示体。
     *
     * @param lookup 溯源查询结果
     * @return 展示体
     */
    public static ProvenanceView of(
            com.company.bj.agent.memorykb.factory.provenance.ProvenanceQueryService.ProvenanceLookup lookup) {
        List<String> refs = lookup.sourceRefs().stream()
                .map(ref -> ref.sourceId() + (ref.location() == null ? "" : " · " + ref.location()))
                .toList();
        return new ProvenanceView(lookup.itemId(), lookup.title(),
                lookup.itemFound(), lookup.hasProvenance(), refs);
    }
}
