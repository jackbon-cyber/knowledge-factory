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
    IGNORED;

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
