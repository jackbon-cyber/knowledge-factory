package com.company.bj.agent.memorykb.factory.trace;

import java.time.Instant;
import java.util.List;

/**
 * 一次业务智能体运行的完整轨迹。
 *
 * <p>轨迹承载「大家实际怎么用」这一层隐性知识 ——
 * 只存输入与输出的话，策展就退化成瞎猜，无法归纳出贴近实际的技能。
 *
 * @param id        轨迹标识
 * @param agentId  发起方标识
 * @param sessionId 所属会话标识
 * @param input    用户输入
 * @param steps    工具调用链，按发生顺序排列
 * @param output   最终输出
 * @param createdAt 运行时间
 */
public record AgentTrace(
        String id,
        String agentId,
        String sessionId,
        String input,
        List<TraceStep> steps,
        String output,
        Instant createdAt) {

    /**
     * 构造一条轨迹。
     *
     * @param id         轨迹标识
     * @param agentId   发起方标识
     * @param sessionId 会话标识
     * @param input     用户输入
     * @param steps     工具调用链
     * @param output    最终输出
     * @param createdAt 运行时间
     * @return 轨迹
     * @throws IllegalArgumentException 标识或输入为空时抛出
     */
    public static AgentTrace of(String id, String agentId, String sessionId,
                                String input, List<TraceStep> steps,
                                String output, Instant createdAt) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("trace id must not be blank");
        }
        if (agentId == null || agentId.isBlank()) {
            throw new IllegalArgumentException("agent id must not be blank");
        }
        if (input == null) {
            throw new IllegalArgumentException("trace input must not be null");
        }
        return new AgentTrace(id, agentId,
                sessionId == null || sessionId.isBlank() ? "default" : sessionId,
                input, steps == null ? List.of() : List.copyOf(steps),
                output == null ? "" : output, createdAt);
    }
}
