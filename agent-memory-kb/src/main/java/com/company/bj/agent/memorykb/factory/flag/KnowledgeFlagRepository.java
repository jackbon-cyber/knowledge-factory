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
     * 按状态与业务域查询标记。
     *
     * <p>域隔离的读侧入口 —— 策展按域取待处理标记，
     * 观测视图按域统计缺口积压。
     *
     * <p><b>默认实现退化为「取全部再过滤」</b>：这样存量仓储实现
     * 与测试替身不必立刻跟上 —— 它们仍能工作，只是效率低一些。
     * 真实实现（{@code JdbcKnowledgeFlagRepository}）走 SQL 下推。
     *
     * @param status   状态
     * @param domainId 业务域标识，空白时回落为缺省域
     * @return 标记列表
     */
    default List<KnowledgeFlag> findByStatusAndDomain(FlagStatus status, String domainId) {
        String normalized = com.company.bj.agent.memorykb.factory.domain.KnowledgeDomain
                .normalize(domainId);
        return findByStatus(status).stream()
                .filter(flag -> normalized.equals(flag.domainId()))
                .toList();
    }

    /**
     * 更新标记状态。
     *
     * @param id       标记标识
     * @param newStatus 目标状态
     * @return 是否确实更新了（标识不存在时为 {@code false}）
     */
    boolean updateStatus(String id, FlagStatus newStatus);

    /**
     * 查询创建时间早于给定阈值的标记。
     *
     * <p>用于老化清理 —— 找出「堆了很久还没人管」的标记。
     * 返回结果按上报时间升序，保证清理顺序稳定可复现。
     *
     * <p><b>默认实现抛异常</b>：这是阶段三新增的端口方法，
     * 用 default 抛出而不是抽象方法，是为了<b>不破坏既有实现</b> ——
     * 存量仓储与测试替身不必立刻跟上新方法。
     *
     * @param threshold 阈值时刻
     * @return 早于阈值创建的标记列表
     * @throws UnsupportedOperationException 实现未支持该查询时抛出
     */
    default List<KnowledgeFlag> findCreatedBefore(java.time.Instant threshold) {
        throw new UnsupportedOperationException("该实现未支持按创建时间查询标记");
    }
}
