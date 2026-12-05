package com.company.bj.agent.memorykb.web.dto;

/**
 * 审核动作的请求体。
 *
 * @param reviewer 审核者标识
 * @param reason   审核理由（驳回时必填）
 */
public record ApprovalRequest(String reviewer, String reason) {
}
