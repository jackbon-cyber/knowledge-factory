package com.company.bj.agent.memorykb.factory.approval;

import java.util.List;
import java.util.Optional;

/**
 * 修复方案仓储端口。
 *
 * <p>方案是<b>工作项</b> —— 有状态、会流转，因此与审核记录分表存放
 * （见 design.md D4）。
 */
public interface CurationProposalRepository {

    /**
     * 保存或更新一条方案。
     *
     * @param plan 方案
     */
    void save(CurationProposal plan);

    /**
     * 按标识查询方案。
     *
     * @param id 方案标识
     * @return 方案，不存在时为空
     */
    Optional<CurationProposal> findById(String id);

    /**
     * 查询处于指定状态的方案，按提交时间升序排列。
     *
     * <p>审核队列按提交时间升序 —— 最早的方案先审，
     * 避免早提交的问题被无限期推后。
     *
     * @param status 方案状态
     * @param limit  返回条数上限
     * @return 方案列表
     */
    List<CurationProposal> findByStatus(PlanStatus status, int limit);

    /**
     * 按关联标记标识查询方案。
     *
     * <p>用于「同一标记不重复排队」—— 若该标记已有未终结方案，
     * 策展不再为它产出新方案。
     *
     * @param flagId 标记标识
     * @return 该标记关联的方案列表
     */
    List<CurationProposal> findByFlagId(String flagId);

    /**
     * 统计处于指定状态的方案数量 —— 审核积压量可观测。
     *
     * @param status 方案状态
     * @return 方案数量
     */
    long countByStatus(PlanStatus status);
}
