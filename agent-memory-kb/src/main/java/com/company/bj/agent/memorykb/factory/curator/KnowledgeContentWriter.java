package com.company.bj.agent.memorykb.factory.curator;

/**
 * 知识正文写入端口 —— 向量库的写入能力。
 *
 * <p><b>为什么要抽端口</b>：策展要往向量库写正文与向量，
 * 但那条路径要经过嵌入模型与向量库 HTTP 调用。
 * 端到端测试需要验证「第二轮不犯」这个行为，
 * 若直接依赖 {@code IngestionService}，测试就得拉起嵌入模型与向量库 ——
 * 而断言的重点是<b>闭环行为</b>，不是向量库的 IO。
 *
 * <p>这与本工程既有的端口模式一致：{@code KnowledgeRetriever}、
 * {@code LongTermStore}、{@code DocumentParser} 都是端口 + 平台实现。
 */
public interface KnowledgeContentWriter {

    /**
     * 写入一条知识正文。
     *
     * <p>实现必须保证<b>幂等</b>：同一个 {@code documentId} 重复写入
     * 不应让集合里的记录数增长 —— 策展可能对同一条目重试。
     *
     * @param documentId 文档标识，与治理库里的条目关联
     * @param title      标题
     * @param content    正文
     */
    void write(String documentId, String title, String content);

    /**
     * 写入一条知识正文 —— 指定业务域。
     *
     * <p><b>域标识要进切片元数据</b>：检索按域过滤时，条件必须能下推到向量库，
     * 否则只能「先取 topK 再剔除」，被剔除的命中会占用 topK 名额。
     *
     * @param documentId 文档标识，与治理库里的条目关联
     * @param title      标题
     * @param content    正文
     * @param domainId   业务域标识，空白时按缺省域处理
     */
    default void write(String documentId, String title, String content, String domainId) {
        write(documentId, title, content);
    }
}
