package com.company.bj.agent.memorykb.web.dto;

/**
 * 审核动作的响应体。
 *
 * <p><b>用结构化响应而不是裸字符串</b>：裸字符串在响应编码未显式声明时
 * 会被降级成 ISO-8859-1，中文说明会变成一串问号 ——
 * 审核者看到「????????」根本不知道发生了什么。
 * 走 JSON 则由统一的消息转换器处理编码，且调用方能拿到结构化字段。
 *
 * @param success  动作是否成功
 * @param message  结果说明（人类可读）
 * @param proposalId 相关方案标识，无关联时为空
 */
public record ApprovalResultView(boolean success, String message, String proposalId) {

    /**
     * 构造成功结果。
     *
     * @param message    结果说明
     * @param proposalId 方案标识
     * @return 成功结果
     */
    public static ApprovalResultView success(String message, String proposalId) {
        return new ApprovalResultView(true, message, proposalId);
    }

    /**
     * 构造失败结果。
     *
     * @param message    结果说明
     * @param proposalId 方案标识
     * @return 失败结果
     */
    public static ApprovalResultView failure(String message, String proposalId) {
        return new ApprovalResultView(false, message, proposalId);
    }
}
