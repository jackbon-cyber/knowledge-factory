package com.company.bj.agent.memorykb.factory.flag;

import java.util.List;
import java.util.Optional;

/**
 * 缺口标记仓储端口。
 *
 * <p>抽成接口而非直接用 JdbcTemplate，是为了让策展逻辑不依赖具体存储实现 ——
 * 阶段一用 H2 跑通，生产换库时策展代码不动。
 */
public interface KnowledgeFlagRepository {

    /**
     * 保存一条标记。
     *
     * @param flag 标记
     */
    void save(KnowledgeFlag flag);

    /**
     * 按标识查询标记。
     *
     * @param id 标记标识
     * @return 标记，不存在时为空
     */
    Optional<KnowledgeFlag> findById(String id);

    /**
     * 按状态查询标记。
     *
     * <p>返回结果按上报时间<b>升序</b>排列 —— 最早的缺口优先处理。
     *
     * @param status 状态
     * @return 标记列表
     */
    List<KnowledgeFlag> findByStatus(FlagStatus status);

    /**
     * 更新标记状态。
     *
     * @param id       标记标识
     * @param newStatus 目标状态
     * @return 是否确实更新了（标识不存在时为 {@code false}）
     */
    boolean updateStatus(String id, FlagStatus newStatus);
}
