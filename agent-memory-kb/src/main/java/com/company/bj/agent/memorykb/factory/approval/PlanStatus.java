package com.company.bj.agent.memorykb.factory.approval;

/**
 * 修复方案的状态。
 *
 * <p>方案是<b>工作项</b>而非事件 —— 它有状态、会流转，因此与审核记录分表存放。
 *
 * <p>状态流转：
 * <pre>
 *   PENDING_REVIEW ──批准──&gt; APPROVED ──写入成功──&gt; WRITTEN
 *         │  ▲                    │
 *         │  └──驳回后再次提交────┘
 *         └──驳回──&gt; REJECTED
 *                          │
 *                    写入失败
 *                          ▼
 *                     WRITE_FAILED ──重试──&gt; APPROVED
 * </pre>
 *
 * <p><b>为什么驳回后能再次提交</b>：驳回的是<b>这一次修复方案</b>，
 * 不是<b>这个问题的存在</b>。丢弃方案会让下一次策展从零重新推导同一个问题 ——
 * 白白消耗模型调用，而且两次推导可能给出不同答案，
 * 反而让审核者无从比较（见 design.md D5）。
 */
public enum PlanStatus {

    /** 待审核：已产出方案，尚未有人签字。 */
    PENDING_REVIEW,

    /** 已批准：审核通过，等待写入知识库。 */
    APPROVED,

    /** 已驳回：审核未通过，方案内容保留，可修正后再次提交。 */
    REJECTED,

    /** 已写入：方案已成功写入知识库。 */
    WRITTEN,

    /** 写入失败：批准后写入知识库失败，方案保留可重试。 */
    WRITE_FAILED;

    /**
     * 解析状态取值。
     *
     * @param value 状态字符串
     * @return 状态枚举
     * @throws IllegalArgumentException 取值非法时抛出
     */
    public static PlanStatus parse(String value) {
        if (value == null) {
            throw new IllegalArgumentException("方案状态不能为空");
        }
        for (PlanStatus status : values()) {
            if (status.name().equalsIgnoreCase(value)) {
                return status;
            }
        }
        throw new IllegalArgumentException("非法的方案状态：" + value);
    }

    /**
     * 判断该状态是否仍在审核流程中未终结。
     *
     * <p>用于「同一标记不重复排队」—— 一个标记已有未终结方案时，
     * 策展不再为它产出新方案。
     *
     * @return 是否未终结
     */
    public boolean isOpen() {
        return this == PENDING_REVIEW || this == APPROVED || this == WRITE_FAILED;
    }
}
