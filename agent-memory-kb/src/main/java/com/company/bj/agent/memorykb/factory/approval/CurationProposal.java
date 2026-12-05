package com.company.bj.agent.memorykb.factory.approval;

import java.time.Instant;
import java.util.Objects;

/**
 * 策展产出的修复方案 —— 待审核的工作项。
 *
 * <p>方案记录它引用的三个来源（标记、轨迹、信源）。这不是可选的元数据：
 * 阶段一的三来源纪律（「标记 + 轨迹 + 信源缺一不可」）在<b>审核环节</b>才真正有约束力 ——
 * 自动写入时没人能拦住「只看了标记就改」，但审核者看到方案里没有信源引用，他能。
 *
 * @param id            方案标识
 * @param flagId        关联的缺口标记标识
 * @param title         方案标题
 * @param content       方案正文 —— 拟写入知识库的内容
 * @param sourceId      引用的原始信源标识，可为空
 * @param traceId       引用的运行轨迹标识，可为空
 * @param status        方案状态
 * @param submittedAt   提交时间
 * @param writtenAt     写入知识库的时间，未写入时为空
 * @param failureReason 写入失败的原因，未失败时为空
 */
public record CurationProposal(
    String id,
    String flagId,
    String title,
    String content,
    String sourceId,
    String traceId,
    PlanStatus status,
    Instant submittedAt,
    Instant writtenAt,
    String failureReason) {

    /**
     * 规范化并校验字段。
     */
    public CurationProposal {
        Objects.requireNonNull(id, "方案标识不能为空");
        Objects.requireNonNull(flagId, "关联标记标识不能为空");
        Objects.requireNonNull(title, "方案标题不能为空");
        Objects.requireNonNull(content, "方案正文不能为空");
        Objects.requireNonNull(status, "方案状态不能为空");
        Objects.requireNonNull(submittedAt, "提交时间不能为空");
        if (id.isBlank()) {
            throw new IllegalArgumentException("方案标识不能为空");
        }
        if (flagId.isBlank()) {
            throw new IllegalArgumentException("关联标记标识不能为空");
        }
        if (title.isBlank()) {
            throw new IllegalArgumentException("方案标题不能为空");
        }
        if (content.isBlank()) {
            throw new IllegalArgumentException("方案正文不能为空");
        }
    }

    /**
     * 构造一条待审核的方案。
     *
     * @param id       方案标识
     * @param flagId   关联标记标识
     * @param title    方案标题
     * @param content  方案正文
     * @param sourceId 引用的信源标识，可为空
     * @param traceId  引用的轨迹标识，可为空
     * @param submittedAt 提交时间
     * @return 待审核方案
     */
    public static CurationProposal pendingReview(String id, String flagId, String title,
            String content, String sourceId, String traceId, Instant submittedAt) {
        return new CurationProposal(id, flagId, title, content, sourceId, traceId,
                PlanStatus.PENDING_REVIEW, submittedAt, null, null);
    }

    /**
     * 转为已批准。
     *
     * @return 已批准的方案
     */
    public CurationProposal approve() {
        return new CurationProposal(id, flagId, title, content, sourceId, traceId,
                PlanStatus.APPROVED, submittedAt, writtenAt, failureReason);
    }

    /**
     * 转为已驳回。方案内容与依据全部保留。
     *
     * @return 已驳回的方案
     */
    public CurationProposal reject() {
        return new CurationProposal(id, flagId, title, content, sourceId, traceId,
                PlanStatus.REJECTED, submittedAt, writtenAt, failureReason);
    }

    /**
     * 转为已写入。
     *
     * @param writtenAt 写入时间
     * @return 已写入的方案
     */
    public CurationProposal markWritten(Instant writtenAt) {
        return new CurationProposal(id, flagId, title, content, sourceId, traceId,
                PlanStatus.WRITTEN, submittedAt, writtenAt, null);
    }

    /**
     * 转为写入失败。方案保留可重试，不丢弃。
     *
     * @param reason 失败原因
     * @return 写入失败的方案
     */
    public CurationProposal markWriteFailed(String reason) {
        return new CurationProposal(id, flagId, title, content, sourceId, traceId,
                PlanStatus.WRITE_FAILED, submittedAt, writtenAt, reason);
    }

    /**
     * 驳回后再次提交 —— 回到待审核状态，保留全部内容与依据。
     *
     * @return 重新提交的方案
     */
    public CurationProposal resubmit() {
        return new CurationProposal(id, flagId, title, content, sourceId, traceId,
                PlanStatus.PENDING_REVIEW, submittedAt, writtenAt, failureReason);
    }
}
