package com.company.bj.agent.memorykb.factory.provenance;

import java.util.List;

/**
 * 信源冲突记录。
 *
 * <p>多个信源对同一事实给出不同版本时，系统记录冲突及涉及的信源，
 * <b>不静默选取其一</b>。静默取舍会让「引用的是哪条」无从查证 ——
 * 而这正是错误知识被自我强化的起点。
 *
 * @param topic        冲突主题
 * @param sourceIds    涉及的信源标识
 * @param recordedAt   记录时间
 * @param resolved     是否已裁决
 * @param resolution   裁决结论，可为 {@code null}
 */
public record SourceConflict(String topic, List<String> sourceIds,
                             java.time.Instant recordedAt, boolean resolved, String resolution) {

    /**
     * 构造一条未裁决的冲突记录。
     *
     * @param topic      冲突主题
     * @param sourceIds  涉及的信源标识
     * @param recordedAt 记录时间
     * @return 冲突记录
     * @throws IllegalArgumentException 主题为空或信源少于两个时抛出
     */
    public static SourceConflict unresolved(String topic, List<String> sourceIds,
                                            java.time.Instant recordedAt) {
        if (topic == null || topic.isBlank()) {
            throw new IllegalArgumentException("conflict topic must not be blank");
        }
        if (sourceIds == null || sourceIds.size() < 2) {
            throw new IllegalArgumentException("a conflict needs at least two sources");
        }
        return new SourceConflict(topic, List.copyOf(sourceIds), recordedAt, false, null);
    }

    /**
     * 返回裁决后的冲突记录。
     *
     * @param resolution 裁决结论
     * @return 已裁决的冲突记录
     */
    public SourceConflict resolvedWith(String resolution) {
        return new SourceConflict(topic, sourceIds, recordedAt, true, resolution);
    }
}
