package com.company.bj.agent.memorykb.factory.approval;

/**
 * 审核结论。
 *
 * <p>只有两种：批准或驳回。没有「暂缓」—— 暂缓会让方案悬在队列里，
 * 既不终结也不推进，审核者下次看到它还得重新判断一遍。
 * 想缓办，正确做法是<b>不审核</b>，让方案保持待审核状态。
 */
public enum ApprovalDecision {

    /** 批准：触发知识库写入。 */
    APPROVED,

    /** 驳回：不写知识库，方案保留可再次提交。 */
    REJECTED;

    /**
     * 解析审核结论。
     *
     * @param value 结论字符串
     * @return 结论枚举
     * @throws IllegalArgumentException 取值非法时抛出
     */
    public static ApprovalDecision parse(String value) {
        if (value == null) {
            throw new IllegalArgumentException("审核结论不能为空");
        }
        for (ApprovalDecision decision : values()) {
            if (decision.name().equalsIgnoreCase(value)) {
                return decision;
            }
        }
        throw new IllegalArgumentException("非法的审核结论：" + value);
    }
}
