package com.company.bj.agent.memorykb.factory.agent;

import com.company.bj.agent.memorykb.factory.domain.KnowledgeDomain;

/**
 * 业务智能体的注册信息。
 *
 * <p>注册信息回答「这个智能体是谁、它属于哪个域」。
 * 有了它，「这条缺口是谁报的」才有答案 ——
 * 而这恰恰是判断「这条知识该不该进共享库」的唯一依据。
 *
 * @param reporterId  上报方标识 —— 写入缺口标记与轨迹时使用
 * @param domainId   业务域标识 —— 决定该智能体的知识归属与可见范围
 * @param agentName  智能体显示名
 */
public record AgentRegistration(String reporterId, String domainId, String agentName) {

    /**
     * 构造注册信息 —— 域标识空白时回落为缺省域。
     *
     * @param reporterId 上报方标识
     * @param domainId  业务域标识
     * @param agentName 智能体显示名
     * @throws IllegalArgumentException 上报方标识为空时抛出
     */
    public AgentRegistration {
        if (reporterId == null || reporterId.isBlank()) {
            throw new IllegalArgumentException("reporter id must not be blank");
        }
        reporterId = reporterId.trim();
        domainId = KnowledgeDomain.normalize(domainId);
        agentName = agentName == null || agentName.isBlank() ? reporterId : agentName.trim();
    }

    /**
     * 构造未注册智能体的回落注册信息。
     *
     * <p><b>为什么回落为智能体名而不是固定值</b>：若回落成固定值，
     * 所有未注册的接入方会共用同一个上报方标识 ——
     * 治理侧将完全无法区分它们。回落为智能体名至少保留了可区分性。
     *
     * @param agentName 智能体名称
     * @return 回落注册信息
     */
    public static AgentRegistration unregistered(String agentName) {
        String name = agentName == null || agentName.isBlank() ? "business-agent" : agentName.trim();
        return new AgentRegistration(name, KnowledgeDomain.normalize(null), name);
    }
}
