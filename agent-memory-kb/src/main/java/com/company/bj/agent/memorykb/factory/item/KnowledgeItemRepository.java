package com.company.bj.agent.memorykb.factory.item;

import java.util.List;
import java.util.Optional;

/**
 * 知识条目仓储端口。
 */
public interface KnowledgeItemRepository {

    /**
     * 保存一条条目。
     *
     * @param item 条目
     */
    void save(KnowledgeItem item);

    /**
     * 更新一条已存在的条目 —— 状态流转与版本替换。
     *
     * <p><b>与 {@link #save(KnowledgeItem)} 分开而不是合并</b>：
     * {@code save} 的语义是「新增一条记录」，混入更新后
     * 调用方会误以为「保存」是幂等的全量覆盖 —— 而它其实是纯 INSERT，
     * 对已存在的标识会直接主键冲突。
     *
     * <p><b>为什么必须有更新能力</b>：条目状态的三态流转
     * （草稿 → 生效 → 归档）本质上是<b>改已存在的行</b>，
     * 没有这条方法，状态机根本无法成立。
     *
     * @param item 条目
     * @throws UnsupportedOperationException 实现未支持更新时抛出
     */
    default void update(KnowledgeItem item) {
        throw new UnsupportedOperationException("该实现未支持更新条目");
    }

    /**
     * 按标识查询条目。
     *
     * @param id 条目标识
     * @return 条目，不存在时为空
     */
    Optional<KnowledgeItem> findById(String id);

    /**
     * 按关联文档标识查询最新条目。
     *
     * @param documentId 文档标识
     * @return 最新条目，不存在时为空
     */
    Optional<KnowledgeItem> findLatestByDocumentId(String documentId);

    /**
     * 按状态查询条目。
     *
     * @param status 状态
     * @return 条目列表
     */
    List<KnowledgeItem> findByStatus(ItemStatus status);

    /**
     * 按业务域查询条目。
     *
     * <p>域隔离的读侧入口 —— 观测视图按域统计条目分布时使用。
     *
     * <p><b>默认实现退化为「取全部再过滤」</b>：存量仓储实现与测试替身
     * 不必立刻跟上 —— 它们仍能工作，只是效率低一些。
     *
     * @param domainId 业务域标识，空白时回落为缺省域
     * @return 该域下的条目列表
     */
    default List<KnowledgeItem> findByDomain(String domainId) {
        String normalized = com.company.bj.agent.memorykb.factory.domain.KnowledgeDomain
                .normalize(domainId);
        return findAll().stream()
                .filter(item -> normalized.equals(item.domainId()))
                .toList();
    }

    /**
     * 查询一个文档的全部历史版本。
     *
     * <p>归档的条目仍可通过本方法查回 —— 归档不等于删除，
     * 数据回溯时需要历史版本。
     *
     * @param documentId 文档标识
     * @return 版本列表，按版本号升序
     */
    List<KnowledgeItem> findAllVersions(String documentId);

    /**
     * 查询在给定时刻真正生效的条目。
     *
     * <p><b>「生效」不等于「effective_from 不晚于该时刻」</b> —— 若按后者过滤，
     * 一个条目的 v1（生效于 1 月）与 v2（生效于 3 月）在查 2 月时都会命中，
     * 检索结果里同时出现旧版和它的后继版本，等于没做版本治理。
     * 本方法取每个文档下 {@code effective_from <= at} 的最大版本行 ——
     * 即该时刻「在效的那一版」。
     *
     * @param at 查询时刻
     * @return 在该时刻生效的条目列表
     * @throws UnsupportedOperationException 实现未支持该查询时抛出
     */
    default List<KnowledgeItem> findEffectiveAt(java.time.Instant at) {
        throw new UnsupportedOperationException("该实现未支持按生效时间查询条目");
    }

    /**
     * 查询在给定时刻生效且处于指定状态的条目。
     *
     * @param at     查询时刻
     * @param status 状态
     * @return 满足条件的条目列表
     */
    default List<KnowledgeItem> findEffectiveAt(java.time.Instant at, ItemStatus status) {
        List<KnowledgeItem> all = findEffectiveAt(at);
        List<KnowledgeItem> filtered = new java.util.ArrayList<>();
        for (KnowledgeItem item : all) {
            if (item.status() == status) {
                filtered.add(item);
            }
        }
        return filtered;
    }

    /**
     * 读取全部条目。
     *
     * <p>用于一致性巡检 —— 需要「关系库侧的全部文档标识」才能与向量库做差集。
     * 治理数据量级在万级，一次全量读取可接受。
     *
     * <p><b>默认实现抛异常</b>：阶段三新增的端口方法，
     * 用 default 抛出而不设为抽象，是为了不破坏既有实现。
     *
     * @return 全部条目列表
     * @throws UnsupportedOperationException 实现未支持该查询时抛出
     */
    default List<KnowledgeItem> findAll() {
        throw new UnsupportedOperationException("该实现未支持读取全部条目");
    }
}
