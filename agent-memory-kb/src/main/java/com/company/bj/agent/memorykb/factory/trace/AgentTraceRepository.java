package com.company.bj.agent.memorykb.factory.trace;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 运行轨迹仓储端口。
 */
public interface AgentTraceRepository {

    /**
     * 保存一条轨迹。
     *
     * @param trace 轨迹
     */
    void save(AgentTrace trace);

    /**
     * 按标识查询轨迹。
     *
     * @param id 轨迹标识
     * @return 轨迹，不存在时为空
     */
    Optional<AgentTrace> findById(String id);

    /**
     * 按轨迹标识集合批量查询。
     *
     * <p>策展拿到一条标记后，需要读它关联的轨迹；
     * 标记可能没关联轨迹，这时返回空列表。
     *
     * @param ids 轨迹标识集合
     * @return 轨迹列表
     */
    List<AgentTrace> findByIds(Collection<String> ids);

    /**
     * 按发起方标识查询轨迹。
     *
     * @param agentId 发起方标识
     * @return 轨迹列表
     */
    List<AgentTrace> findByAgentId(String agentId);
}
