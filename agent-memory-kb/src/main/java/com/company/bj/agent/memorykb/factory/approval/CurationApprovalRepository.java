package com.company.bj.agent.memorykb.factory.approval;

import java.util.List;

/**
 * 审核记录仓储端口。
 *
 * <p>审核记录是<b>只追加事件流</b> —— 不覆盖、不删除。
 * 一个方案被多次审核时，全部动作都要留痕。
 */
public interface CurationApprovalRepository {

    /**
     * 追加一条审核记录。
     *
     * @param approval 审核记录
     */
    void append(CurationApproval approval);

    /**
     * 按方案标识查询其全部审核记录，按审核时间先后排列。
     *
     * @param planId 方案标识
     * @return 审核记录列表
     */
    List<CurationApproval> findByPlanId(String planId);
}
