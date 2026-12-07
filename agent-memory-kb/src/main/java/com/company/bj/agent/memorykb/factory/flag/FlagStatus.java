package com.company.bj.agent.memorykb.factory.flag;

/**
 * 缺口标记的状态。
 *
 * <p>状态流转是标记记录的生命线 —— 没有它，标记表只会只增不减，
 * 策展的输入质量会迅速下降，到后来要处理几百条早已过时的历史标记。
 */
public enum FlagStatus {

    /** 待处理：已上报，等待策展。 */
    PENDING,

    /** 已解决：策展处理完毕，知识库已更新。 */
    RESOLVED,

    /** 已忽略：经判定无需处理。 */
    IGNORED,

    /**
     * 已失效：创建时间超过老化阈值，被清理流程置为失效。
     *
     * <p><b>与「已忽略」的区别</b>：「已忽略」是<b>有人判定了</b>「不用管」，
     * 「已失效」是<b>时间过去了</b>「大概没人管了」—— 前者是有判断的结论，
     * 后者只是没有结论的事实。两者混为一谈会让「有人明确判定无需处理」
     * 这条信息丢失。
     *
     * <p><b>已失效不等于已删除</b>：原始上报内容与时间全部保留 ——
     * 标记记录是「谁在什么时候觉得哪里不对」的审计线索，删了就查不到依据。
     */
    STALE;

    /**
     * 解析状态取值。
     *
     * @param raw 原始文本
     * @return 对应状态
     * @throws IllegalArgumentException 取值不合法时抛出
     */
    public static FlagStatus parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("status must not be blank");
        }
        for (FlagStatus status : values()) {
            if (status.name().equalsIgnoreCase(raw.trim())) {
                return status;
            }
        }
        throw new IllegalArgumentException("unsupported flag status: " + raw);
    }
}
