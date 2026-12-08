package com.company.bj.agent.memorykb.web.dto;

import java.time.Instant;
import java.util.List;

/**
 * 审核队列与审核动作的响应体。
 *
 * @param proposalId 方案标识
 * @param flagId     关联的缺口标记标识
 * @param domainId   所属业务域标识 —— 审核者据此判断该按谁的规范审
 * @param title      方案标题
 * @param content    方案正文
 * @param sourceId   引用的权威信源标识
 * @param traceId    引用的运行轨迹标识
 * @param status     方案状态
 * @param submittedAt 提交时间
 * @param decisions  该方案的审核历史，按时间先后排列
 */
public record ApprovalView(
    String proposalId,
    String flagId,
    String domainId,
    String title,
    String content,
    String sourceId,
    String traceId,
    String status,
    Instant submittedAt,
    List<DecisionView> decisions) {

    /**
     * 单条审核动作的展示体。
     *
     * @param decision 审核结论
     * @param reviewer 审核者标识
     * @param decidedAt 审核时间
     * @param reason   审核理由
     */
    public record DecisionView(String decision, String reviewer, Instant decidedAt, String reason) {
    }
}
