package com.company.bj.agent.memorykb.factory.approval;

import java.time.Instant;
import java.util.Objects;

/**
 * 审核动作的只追加记录。
 *
 * <p><b>不覆盖不删除</b> —— 审核是事件，事件发生过就是发生过的。
 * 一个方案被多次审核（先驳回、修正后再批准），两次动作都要留痕 ——
 * 否则无法回答「这条知识是怎么被放行的」。
 *
 * @param id         审核记录标识
 * @param planId     被审核的方案标识
 * @param decision   审核结论
 * @param reviewer   审核者标识
 * @param decidedAt  审核时间
 * @param reason     审核理由
 */
public record CurationApproval(
    String id,
    String planId,
    ApprovalDecision decision,
    String reviewer,
    Instant decidedAt,
    String reason) {

    /**
     * 规范化并校验字段。
     */
    public CurationApproval {
        Objects.requireNonNull(id, "审核记录标识不能为空");
        Objects.requireNonNull(planId, "方案标识不能为空");
        Objects.requireNonNull(decision, "审核结论不能为空");
        Objects.requireNonNull(reviewer, "审核者不能为空");
        Objects.requireNonNull(decidedAt, "审核时间不能为空");
        if (id.isBlank()) {
            throw new IllegalArgumentException("审核记录标识不能为空");
        }
        if (planId.isBlank()) {
            throw new IllegalArgumentException("方案标识不能为空");
        }
        if (reviewer.isBlank()) {
            throw new IllegalArgumentException("审核者不能为空");
        }
    }

    /**
     * 构造一条审核记录。
     *
     * @param id        审核记录标识
     * @param planId    方案标识
     * @param decision  审核结论
     * @param reviewer  审核者标识
     * @param decidedAt 审核时间
     * @param reason    审核理由
     * @return 审核记录
     */
    public static CurationApproval of(String id, String planId, ApprovalDecision decision,
            String reviewer, Instant decidedAt, String reason) {
        return new CurationApproval(id, planId, decision, reviewer, decidedAt, reason);
    }
}
