package com.company.bj.agent.memorykb.web.dto;

import com.company.bj.agent.memorykb.factory.item.KnowledgeItem;
import java.time.Instant;
import java.util.List;

/**
 * 知识条目的展示体。
 *
 * <p><b>不直接暴露 {@link KnowledgeItem}</b>：条目是关系库实体，
 * 直接序列化会把内部字段（溯源引用的内部结构、状态枚举名）一并暴露出去，
 * 也会让接口契约与存储结构绑死 —— 存储改了，接口就跟着坏。
 *
 * @param itemId         条目标识
 * @param documentId     文档标识 —— 同一文档的多个版本共享它
 * @param type           条目类型
 * @param title          标题
 * @param version        版本号
 * @param effectiveFrom  生效时间
 * @param status         状态：草稿 / 生效 / 归档
 * @param sourceRefs     溯源引用摘要
 * @param updatedAt      更新时间
 */
public record KnowledgeItemView(
        String itemId,
        String documentId,
        String type,
        String title,
        int version,
        Instant effectiveFrom,
        String status,
        List<String> sourceRefs,
        Instant updatedAt) {

    /**
     * 把条目转成展示体。
     *
     * @param item 条目
     * @return 展示体
     */
    public static KnowledgeItemView of(KnowledgeItem item) {
        List<String> refs = item.sourceRefs().stream()
                .map(ref -> ref.sourceId() + (ref.location() == null ? "" : " · " + ref.location()))
                .toList();
        return new KnowledgeItemView(item.id(), item.documentId(), item.type().name(),
                item.title(), item.version(), item.effectiveFrom(),
                item.status().name(), refs, item.updatedAt());
    }
}
