package com.company.bj.agent.memorykb.factory.flag;

import com.company.bj.agent.memorykb.factory.domain.KnowledgeDomain;
import java.time.Instant;
import java.util.Objects;

/**
 * 一条知识缺口标记。
 *
 * <p>标记是「哪里不对」的显式记录：至少包含问题描述，可选附带修正建议。
 * 修正建议<b>只是建议，不是结论</b> —— 最终采不采纳由策展依据原始信源决定。
 *
 * @param id          标记标识
 * @param agentId    上报方标识
 * @param domainId   业务域标识 —— 标记的归属边界
 * @param traceId     关联的运行轨迹标识，可为 {@code null}
 * @param issueType   问题类型：缺失或错误
 * @param description 问题描述 —— 哪里不对
 * @param suggestion  修正建议，可为 {@code null}
 * @param status      状态
 * @param createdAt   上报时间
 */
public record KnowledgeFlag(
        String id,
        String agentId,
        String domainId,
        String traceId,
        IssueType issueType,
        String description,
        String suggestion,
        FlagStatus status,
        Instant createdAt) {

    /**
     * 构造一条待处理的新标记 —— 归入缺省业务域。
     *
     * <p>校验放在这里而不是仓储层：标记的合法性是领域规则，
     * 任何构造路径都该被同一道闸门挡住。
     *
     * @param id          标记标识
     * @param agentId    上报方标识
     * @param traceId    关联轨迹标识，可为 {@code null}
     * @param issueType  问题类型
     * @param description 问题描述
     * @param suggestion 修正建议，可为 {@code null}
     * @param createdAt  上报时间
     * @return 状态为待处理的标记
     * @throws IllegalArgumentException 描述为空或 agentId 为空时抛出
     */
    public KnowledgeFlag(String id, String agentId, String traceId, IssueType issueType,
                         String description, String suggestion, FlagStatus status,
                         Instant createdAt) {
        this(id, agentId, KnowledgeDomain.DEFAULT_DOMAIN_ID, traceId, issueType, description,
                suggestion, status, createdAt);
    }

    /**
     * 构造一条待处理的新标记 —— 归入缺省业务域。
     *
     * <p>校验放在这里而不是仓储层：标记的合法性是领域规则，
     * 任何构造路径都该被同一道闸门挡住。
     *
     * @param id          标记标识
     * @param agentId    上报方标识
     * @param traceId    关联轨迹标识，可为 {@code null}
     * @param issueType  问题类型
     * @param description 问题描述
     * @param suggestion 修正建议，可为 {@code null}
     * @param createdAt  上报时间
     * @return 状态为待处理的标记
     * @throws IllegalArgumentException 描述为空或 agentId 为空时抛出
     */
    public static KnowledgeFlag pending(String id, String agentId, String traceId,
                                        IssueType issueType, String description,
                                        String suggestion, Instant createdAt) {
        return pending(id, agentId, KnowledgeDomain.DEFAULT_DOMAIN_ID, traceId, issueType,
                description, suggestion, createdAt);
    }

    /**
     * 构造一条待处理的新标记 —— 指定业务域。
     *
     * @param id          标记标识
     * @param agentId    上报方标识
     * @param domainId   业务域标识，空白时回落为缺省域
     * @param traceId    关联轨迹标识，可为 {@code null}
     * @param issueType  问题类型
     * @param description 问题描述
     * @param suggestion 修正建议，可为 {@code null}
     * @param createdAt  上报时间
     * @return 状态为待处理的标记
     * @throws IllegalArgumentException 描述为空或 agentId 为空时抛出
     */
    public static KnowledgeFlag pending(String id, String agentId, String domainId, String traceId,
                                        IssueType issueType, String description,
                                        String suggestion, Instant createdAt) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("flag id must not be blank");
        }
        if (agentId == null || agentId.isBlank()) {
            throw new IllegalArgumentException("agent id must not be blank");
        }
        if (description == null || description.isBlank()) {
            throw new IllegalArgumentException("flag description must not be blank");
        }
        Objects.requireNonNull(issueType, "issue type must not be null");
        return new KnowledgeFlag(id, agentId, KnowledgeDomain.normalize(domainId), traceId,
                issueType, description, blankToNull(suggestion), FlagStatus.PENDING, createdAt);
    }

    /**
     * 返回状态流转后的标记。
     *
     * @param newStatus 目标状态
     * @return 状态已更新的标记
     */
    public KnowledgeFlag withStatus(FlagStatus newStatus) {
        Objects.requireNonNull(newStatus, "new status must not be null");
        return new KnowledgeFlag(id, agentId, domainId, traceId, issueType, description,
                suggestion, newStatus, createdAt);
    }

    /**
     * 把空白字符串归一为 {@code null}。
     *
     * @param value 原始值
     * @return 归一后的值
     */
    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
