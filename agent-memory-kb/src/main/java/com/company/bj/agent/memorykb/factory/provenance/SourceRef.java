package com.company.bj.agent.memorykb.factory.provenance;

import java.time.Instant;

/**
 * 一条溯源引用：知识条目指回它的原始信源。
 *
 * <p>回答正确不代表引用正确 —— 可能答案对了，但引用的是三个月前的旧文档，
 * 或者标题相似但内容完全不同的一条。所以每条知识都要记下它从哪来、什么时候引的。
 *
 * @param sourceId  信源标识
 * @param location  信源位置（页码、章节、链接）
 * @param authority 该信源的权威等级
 * @param citedAt  引用时间
 */
public record SourceRef(String sourceId, String location, SourceAuthority authority, Instant citedAt) {

    /**
     * 构造一条溯源引用。
     *
     * @param sourceId  信源标识
     * @param location  信源位置
     * @param authority 权威等级
     * @param citedAt  引用时间
     * @return 溯源引用
     * @throws IllegalArgumentException 信源标识为空时抛出
     */
    public static SourceRef of(String sourceId, String location,
                               SourceAuthority authority, Instant citedAt) {
        if (sourceId == null || sourceId.isBlank()) {
            throw new IllegalArgumentException("source id must not be blank");
        }
        return new SourceRef(sourceId, location, authority, citedAt);
    }
}
