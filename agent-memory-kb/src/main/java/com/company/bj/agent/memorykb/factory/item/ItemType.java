package com.company.bj.agent.memorykb.factory.item;

/**
 * 知识条目的类型。
 *
 * <p>三类对应三种使用时机与检索方式：技能是「怎么做」（流程知识），
 * 领域知识是「是什么」（规则口径），数据指引是「从哪取」（路径信息）。
 * 混在一起检索质量必然下降 —— 一半的召回是不相关的。
 */
public enum ItemType {

    /** 技能：可复用的操作方法与套路。 */
    SKILL,

    /** 领域知识：业务口径、规则与背景。 */
    DOMAIN,

    /** 数据访问指引：该去哪取数、怎么取。 */
    DATA_GUIDE;

    /**
     * 解析类型取值。
     *
     * @param raw 原始文本
     * @return 对应类型
     * @throws IllegalArgumentException 取值不合法时抛出
     */
    public static ItemType parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("item type must not be blank");
        }
        for (ItemType type : values()) {
            if (type.name().equalsIgnoreCase(raw.trim())) {
                return type;
            }
        }
        throw new IllegalArgumentException("unsupported item type: " + raw);
    }
}
