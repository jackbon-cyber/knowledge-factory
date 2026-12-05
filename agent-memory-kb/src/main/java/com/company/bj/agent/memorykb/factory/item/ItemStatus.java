package com.company.bj.agent.memorykb.factory.item;

/**
 * 知识条目的状态。
 *
 * <p>三态管理解决「新旧知识混在一起」的问题：
 * 草稿（策展刚生成，未验证）→ 生效（已确认可用）→ 归档（已被替代，但保留可查）。
 *
 * <p><b>归档不等于删除</b> —— 归档的知识仍能被检索到历史版本，
 * 数据回溯时这很关键。
 */
public enum ItemStatus {

    /** 草稿：策展刚生成，尚未确认可用，不参与业务轨检索。 */
    DRAFT,

    /** 生效：已确认可用，参与业务轨检索。 */
    ACTIVE,

    /** 归档：已被替代，不再参与业务轨检索，但保留可按版本查回。 */
    ARCHIVED;

    /**
     * 解析状态取值。
     *
     * @param raw 原始文本
     * @return 对应状态
     * @throws IllegalArgumentException 取值不合法时抛出
     */
    public static ItemStatus parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("item status must not be blank");
        }
        for (ItemStatus status : values()) {
            if (status.name().equalsIgnoreCase(raw.trim())) {
                return status;
            }
        }
        throw new IllegalArgumentException("unsupported item status: " + raw);
    }
}
