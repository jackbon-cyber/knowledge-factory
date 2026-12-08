package com.company.bj.agent.memorykb.web;

import com.company.bj.agent.memorykb.factory.approval.ApprovalService;
import com.company.bj.agent.memorykb.factory.approval.CurationApproval;
import com.company.bj.agent.memorykb.factory.approval.CurationProposal;
import com.company.bj.agent.memorykb.web.dto.ApprovalQueueView;
import com.company.bj.agent.memorykb.web.dto.ApprovalRequest;
import com.company.bj.agent.memorykb.web.dto.ApprovalResultView;
import com.company.bj.agent.memorykb.web.dto.ApprovalView;
import java.util.ArrayList;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 策展审核接口。
 *
 * <p><b>这是 HTTP 端点，不是 Agent 工具</b> —— 它不装配给任何智能体，
 * 因此不破坏「业务智能体对知识库只读」的纪律（阶段一 D7）。
 * 审核动作属于人的职责，不属于模型的职责。
 *
 * <p>写入知识库只发生在这里的「批准」动作上（见阶段二 design.md D1）。
 */
@RestController
@RequestMapping("/api/curation/approval")
public class CurationApprovalController {

    /** 默认返回条数上限。 */
    private static final int DEFAULT_LIMIT = 50;

    /** 审核服务。 */
    private final ApprovalService approvals;

    /**
     * 构造审核接口。
     *
     * @param approvals 审核服务
     */
    public CurationApprovalController(ApprovalService approvals) {
        this.approvals = approvals;
    }

    /**
     * 查询待审核的方案队列。
     *
     * @param limit 返回条数上限
     * @return 审核队列
     */
    @GetMapping("/queue")
    public ApprovalQueueView queue(@RequestParam(required = false) Integer limit,
                                   @RequestParam(required = false) String domainId) {
        int effectiveLimit = limit == null || limit <= 0 ? DEFAULT_LIMIT : limit;
        List<ApprovalView> items = new ArrayList<>();
        for (CurationProposal proposal : approvals.pendingQueue(effectiveLimit, domainId)) {
            items.add(toView(proposal));
        }
        return ApprovalQueueView.of(approvals.pendingBacklog(), approvals.isGateEnabled(), items);
    }

    /**
     * 按标记标识反查方案。
     *
     * @param flagId 标记标识
     * @return 该标记关联的方案列表，无方案时返回空列表
     */
    @GetMapping("/by-flag/{flagId}")
    public List<ApprovalView> byFlag(@PathVariable String flagId) {
        List<ApprovalView> items = new ArrayList<>();
        for (CurationProposal proposal : approvals.findByFlagId(flagId)) {
            items.add(toView(proposal));
        }
        return items;
    }

    /**
     * 批准一条待审核方案 —— 触发知识库写入。
     *
     * @param proposalId 方案标识
     * @param request    审核请求
     * @return 审核结果
     */
    @PostMapping("/{proposalId}/approve")
    public ApprovalResultView approve(@PathVariable String proposalId,
            @RequestBody ApprovalRequest request) {
        String message = approvals.approve(proposalId, reviewer(request), reason(request));
        return toResult(message, proposalId);
    }

    /**
     * 驳回一条待审核方案 —— 不写知识库，方案保留可再次提交。
     *
     * @param proposalId 方案标识
     * @param request    审核请求
     * @return 审核结果
     */
    @PostMapping("/{proposalId}/reject")
    public ApprovalResultView reject(@PathVariable String proposalId,
            @RequestBody ApprovalRequest request) {
        String message = approvals.reject(proposalId, reviewer(request), reason(request));
        return toResult(message, proposalId);
    }

    /**
     * 把被驳回的方案重新提交审核。
     *
     * @param proposalId 方案标识
     * @return 提交结果
     */
    @PostMapping("/{proposalId}/resubmit")
    public ApprovalResultView resubmit(@PathVariable String proposalId) {
        String message = approvals.resubmit(proposalId);
        return toResult(message, proposalId);
    }

    /**
     * 把服务层的结果说明转成结构化响应。
     *
     * <p>失败时 HTTP 状态仍是 200 —— 审核失败是<b>业务结果</b>而非协议错误
     * （方案不存在、不在待审核状态、审核者为空）。用 4xx 会让调用方
     * 把「方案不存在」当成「接口坏了」。
     *
     * @param message    服务层结果说明
     * @param proposalId 方案标识
     * @return 结构化响应
     */
    private ApprovalResultView toResult(String message, String proposalId) {
        boolean success = message != null
                && !message.startsWith("审核失败")
                && !message.startsWith("提交被拒绝");
        return success
                ? ApprovalResultView.success(message, proposalId)
                : ApprovalResultView.failure(message, proposalId);
    }

    /**
     * 查询某条方案的审核历史。
     *
     * @param proposalId 方案标识
     * @return 审核记录列表
     */
    @GetMapping("/{proposalId}/history")
    public List<ApprovalView.DecisionView> history(@PathVariable String proposalId) {
        List<ApprovalView.DecisionView> items = new ArrayList<>();
        for (CurationApproval approval : approvals.approvalHistory(proposalId)) {
            items.add(new ApprovalView.DecisionView(approval.decision().name(),
                    approval.reviewer(), approval.decidedAt(), approval.reason()));
        }
        return items;
    }

    /**
     * 把方案转成展示体。
     *
     * @param proposal 方案
     * @return 展示体
     */
    private ApprovalView toView(CurationProposal proposal) {
        List<ApprovalView.DecisionView> decisions = new ArrayList<>();
        for (CurationApproval approval : approvals.approvalHistory(proposal.id())) {
            decisions.add(new ApprovalView.DecisionView(approval.decision().name(),
                    approval.reviewer(), approval.decidedAt(), approval.reason()));
        }
        return new ApprovalView(proposal.id(), proposal.flagId(), proposal.domainId(), proposal.title(),
                proposal.content(), proposal.sourceId(), proposal.traceId(),
                proposal.status().name(), proposal.submittedAt(), decisions);
    }

    /**
     * 取审核者标识。
     *
     * @param request 审核请求
     * @return 审核者标识
     */
    private String reviewer(ApprovalRequest request) {
        return request == null ? null : request.reviewer();
    }

    /**
     * 取审核理由。
     *
     * @param request 审核请求
     * @return 审核理由
     */
    private String reason(ApprovalRequest request) {
        return request == null ? null : request.reason();
    }
}
