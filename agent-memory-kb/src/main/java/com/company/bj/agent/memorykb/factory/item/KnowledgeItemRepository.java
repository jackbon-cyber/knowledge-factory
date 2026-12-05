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
     * 查询一个文档的全部历史版本。
     *
     * <p>归档的条目仍可通过本方法查回 —— 归档不等于删除，
     * 数据回溯时需要历史版本。
     *
     * @param documentId 文档标识
     * @return 版本列表，按版本号升序
     */
    List<KnowledgeItem> findAllVersions(String documentId);
}
