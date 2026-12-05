package com.company.bj.agent.memorykb.web.dto;

import java.time.Instant;
import java.util.List;

/**
 * 审核队列响应体。
 *
 * @param pendingCount 待审核方案数量 —— 审核是否跟得上产出的可观测指标
 * @param gateEnabled  审核闸门当前是否开启
 * @param items        待审核方案列表，按提交时间升序
 */
public record ApprovalQueueView(
    long pendingCount,
    boolean gateEnabled,
    List<ApprovalView> items) {

    /**
     * 构造审核队列响应。
     *
     * @param pendingCount 待审核数量
     * @param gateEnabled  闸门状态
     * @param items        方案列表
     */
    public static ApprovalQueueView of(long pendingCount, boolean gateEnabled,
            List<ApprovalView> items) {
        return new ApprovalQueueView(pendingCount, gateEnabled, items);
    }
}
