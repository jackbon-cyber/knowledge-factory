package com.company.bj.agent.memorykb.factory.curator;

import java.util.List;

/**
 * 一次策展处理的结果。
 *
 * @param flagId         被处理的标记标识
 * @param status         处理状态
 * @param reason         未成功时的原因
 * @param updatedItemIds 更新了的知识条目标识
 */
public record CuratorOutcome(String flagId, CuratorRun.RunStatus status,
                             String reason, List<String> updatedItemIds) {

    /**
     * 构造一个成功的处理结果。
     *
     * @param flagId         标记标识
     * @param updatedItemIds 更新了的条目标识
     * @return 处理结果
     */
    public static CuratorOutcome succeeded(String flagId, List<String> updatedItemIds) {
        return new CuratorOutcome(flagId, CuratorRun.RunStatus.SUCCESS, null,
                updatedItemIds == null ? List.of() : List.copyOf(updatedItemIds));
    }

    /**
     * 构造一个跳过的处理结果。
     *
     * <p>跳过不是失败 —— 缺少权威信源时保持待处理是<b>刻意</b>的选择，
     * 宁可这条标记多等一轮，也不写入来路不明的结论。
     *
     * @param flagId 标记标识
     * @param reason 跳过原因
     * @return 处理结果
     */
    public static CuratorOutcome skipped(String flagId, String reason) {
        return new CuratorOutcome(flagId, CuratorRun.RunStatus.PARTIAL, reason, List.of());
    }

    /**
     * 构造一个「已产出待审核方案」的处理结果。
     *
     * <p>状态为部分成功：策展确实做完了它该做的（产出方案），
     * 但知识库<b>尚未被修改</b> —— 写入要等审核批准。
     *
     * @param flagId 标记标识
     * @param reason 方案提交说明
     * @return 处理结果
     */
    public static CuratorOutcome submitted(String flagId, String reason) {
        return new CuratorOutcome(flagId, CuratorRun.RunStatus.PARTIAL, reason, List.of());
    }
}
