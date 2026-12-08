package com.company.bj.agent.memorykb.knowledge;

import com.company.bj.agent.memorykb.knowledge.model.RetrievedChunk;
import java.util.List;

/**
 * 知识库检索端口。
 *
 * <p>平台自身的检索契约，<b>不暴露任何向量库类型</b>：调用方只描述
 * "查什么文本、带什么元数据过滤、取几条、相似度下限是多少"，
 * 由具体实现（当前是 {@link ChromaKnowledgeRetriever}）负责翻译成向量库查询。
 *
 * <p>之所以另立端口而不直接复用 AgentScope 的 {@code VDBStoreBase}：
 * 后者的 {@code SearchDocumentDto} 没有 where 过滤字段，
 * 无法承载"按元数据过滤"这一核心需求（见 design.md 决策 D2）。
 */
public interface KnowledgeRetriever {

    /**
     * 按查询文本与元数据过滤条件检索知识库。
     *
     * @param query          查询文本
     * @param filters        元数据过滤条件，无过滤时传空列表
     * @param logic          多条件的组合逻辑，条件为空时该参数无意义
     * @param topK           返回条数上限
     * @param scoreThreshold 相似度下限，得分低于该值的命中被剔除；
     *                       为 {@code null} 时不施加下限
     * @return 命中列表，按相似度<b>降序</b>排列
     */
    List<RetrievedChunk> retrieve(String query, List<FilterCondition> filters,
        FilterLogic logic, int topK, Double scoreThreshold);

    /**
     * 按业务域过滤检索知识库。
     *
     * <p><b>域过滤的语义是白名单式的</b>：指定了业务域就只给这个域的命中；
     * <b>未指定业务域时保留既有行为</b>（不按域过滤）。
     *
     * <p>为什么不是「默认给全部，除非特别排除」：那样的话，
     * 多域部署下忘记传域参数的调用方会看到所有域的知识 ——
     * 而那正是最需要防的场景。白名单式让「忘记传域」表现为
     * 一个显式的选择，而不是静默的数据泄漏。
     *
     * @param query          查询文本
     * @param filters        元数据过滤条件，无过滤时传空列表
     * @param logic          多条件的组合逻辑
     * @param topK           返回条数上限
     * @param scoreThreshold 相似度下限，为 {@code null} 时不施加下限
     * @param domainId       业务域标识；为 {@code null} 或空白时不按域过滤
     * @return 命中列表，按相似度<b>降序</b>排列
     */
    default List<RetrievedChunk> retrieve(String query, List<FilterCondition> filters,
            FilterLogic logic, int topK, Double scoreThreshold, String domainId) {
        return retrieve(query, filters, logic, topK, scoreThreshold);
    }
}
