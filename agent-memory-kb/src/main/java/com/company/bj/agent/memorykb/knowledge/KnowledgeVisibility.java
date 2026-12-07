package com.company.bj.agent.memorykb.knowledge;

import com.company.bj.agent.memorykb.knowledge.model.RetrievedChunk;
import java.util.List;

/**
 * 知识可见性端口 —— 决定哪些知识对业务轨可见。
 *
 * <p><b>为什么检索层需要知道治理状态</b>：阶段三的核心命题是
 * 「回答正确不代表引用正确」—— 一条知识被新版本替代后，旧版本若仍能被检索到，
 * 业务智能体会拿着过期结论继续干活。而治理字段（版本、生效时间、状态）
 * 刻意不进向量库 metadata（见 ADR-001 D1：向量库的元数据列若未在初始化时
 * 显式定义，后续带元数据条件的查询会报错，且排查极费时间），
 * 所以向量库返回的命中里<b>没有</b>「这条知识是不是草稿、是不是已被替代」的信息。
 *
 * <p>本端口就是那道补充信息 —— 由关系库侧的治理元数据回答。
 *
 * <p><b>分层约束</b>：本接口定义在底座层（{@code knowledge} 包），
 * 由增强层（{@code factory} 包）提供实现。底座不依赖增强层 ——
 * 依赖方向永远是单向的（见 ADR-001 D1）。
 */
public interface KnowledgeVisibility {

    /**
     * 过滤命中集合，剔除对业务轨不可见的知识。
     *
     * @param hits 向量库返回的命中
     * @return 过滤后的命中，顺序不变
     */
    List<RetrievedChunk> visible(List<RetrievedChunk> hits);

    /**
     * 是否启用治理过滤。
     *
     * <p><b>关闭时退化为不过滤</b> —— 出问题时能立刻回滚，
     * 而不是让业务轨检索整体失能。
     *
     * @return 是否启用
     */
    boolean enabled();

    /**
     * 无条件放行所有命中的可见性实现。
     *
     * <p>它是<b>底座层的默认实现</b>：底座不知道治理层的存在，
     * 因此必须有一个「什么都不拦」的实现兜底。增强层装配后
     * 会把它替换掉。
     */
    final class Permissive implements KnowledgeVisibility {

        @Override
        public List<RetrievedChunk> visible(List<RetrievedChunk> hits) {
            return hits;
        }

        @Override
        public boolean enabled() {
            return false;
        }
    }
}
