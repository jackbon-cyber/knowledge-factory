package com.company.bj.agent.memorykb.factory.consistency;

import com.company.bj.agent.memorykb.chroma.ChromaClient;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItem;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItemRepository;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 治理存储与向量存储的一致性巡检。
 *
 * <p><b>为什么需要巡检</b>（见阶段三 design.md D5）：阶段一 D2 定下
 * 「先关系库、后向量库」的写入顺序，只保证了「向量写失败」这一种不一致
 * <b>可补偿</b> —— 治理元数据已落库，补偿任务可补齐向量正文。
 * 反方向 —— <b>关系库有条目但向量库没有对应文档</b> —— 是真脱节：
 * 业务智能体检索不到这条知识，而知识条目明明标着「已生效」。
 * 这种脱节只能靠主动巡检发现，等用户报障就晚了。
 *
 * <p><b>巡检只读不写</b>：巡检若同时修改数据，「到底还剩多少问题」这个问题
 * 就永远答不上 —— 修完又巡、巡完又修，问题数量看起来一直在动。
 * 巡检报告与修复动作必须分开。
 *
 * <p><b>向量库不可用时显式说明</b>：不能把「查不了」报成「没有脱节」——
 * 那是最危险的误报。
 */
public class ConsistencyAuditor {

    private static final Logger log = LoggerFactory.getLogger(ConsistencyAuditor.class);

    /** 条目仓储 —— 关系库侧。 */
    private final KnowledgeItemRepository items;

    /** 向量库客户端 —— 可为 {@code null}（未装配时视为不可检查）。 */
    private final ChromaClient chroma;

    /** 向量库集合名。 */
    private final String collectionName;

    /**
     * 构造巡检服务。
     *
     * @param items         条目仓储
     * @param chroma        向量库客户端，可为 {@code null}
     * @param collectionName 向量库集合名
     */
    public ConsistencyAuditor(KnowledgeItemRepository items, ChromaClient chroma,
                              String collectionName) {
        this.items = items;
        this.chroma = chroma;
        this.collectionName = collectionName;
    }

    /**
     * 执行巡检。
     *
     * @return 巡检结果
     */
    public ConsistencyReport audit() {
        List<String> relationalDocumentIds = loadRelationalDocumentIds();

        if (chroma == null) {
            log.info("向量库客户端未装配，一致性巡检无法执行");
            return ConsistencyReport.vectorStoreUnavailable(relationalDocumentIds.size());
        }

        Set<String> vectorDocumentIds;
        try {
            vectorDocumentIds = loadVectorDocumentIds();
        } catch (RuntimeException e) {
            log.warn("读取向量库文档标识失败，一致性巡检无法完成：{}", e.getMessage());
            return ConsistencyReport.vectorStoreUnavailable(relationalDocumentIds.size());
        }

        Set<String> relationalSet = new LinkedHashSet<>(relationalDocumentIds);

        // 方向一：关系库有条目，向量库无对应文档 —— 真脱节。
        List<String> missingInVectorStore = new ArrayList<>();
        for (String documentId : relationalSet) {
            if (!vectorDocumentIds.contains(documentId)) {
                missingInVectorStore.add(documentId);
            }
        }

        // 方向二：向量库有文档，关系库无对应条目 —— 孤儿文档。
        List<String> missingInRelationalStore = new ArrayList<>();
        for (String documentId : vectorDocumentIds) {
            if (!relationalSet.contains(documentId)) {
                missingInRelationalStore.add(documentId);
            }
        }

        return ConsistencyReport.audited(relationalDocumentIds.size(), vectorDocumentIds.size(),
                missingInVectorStore, missingInRelationalStore);
    }

    /**
     * 读取关系库侧的全部文档标识。
     *
     * @return 文档标识列表
     */
    private List<String> loadRelationalDocumentIds() {
        List<String> ids = new ArrayList<>();
        for (KnowledgeItem item : items.findAll()) {
            ids.add(item.documentId());
        }
        return ids;
    }

    /**
     * 读取向量库侧的全部文档标识。
     *
     * <p><b>只取 id 不取正文</b> —— 巡检只需要知道「有没有这个文档」，
     * 不需要内容。把正文拉进内存是纯粹的浪费，且会让巡检结果里混入
     * 知识内容（报告要求不含正文）。
     *
     * @return 文档标识集合
     */
    private Set<String> loadVectorDocumentIds() {
        Set<String> ids = new LinkedHashSet<>();
        // 不传 include 时服务端只返回 id，不返回 documents 与 metadatas
        var result = chroma.getByWhere(collectionName, null, null, null, List.of());
        ids.addAll(result.ids());
        return ids;
    }

    /**
     * 查关系库某文档标识对应的条目是否存在于向量库。
     *
     * <p><b>单条排查用</b> —— 巡检报告给出的是文档标识列表，
     * 排查某一条时用它。
     *
     * @param documentId 文档标识
     * @return 是否存在于向量库
     */
    public Optional<Boolean> existsInVectorStore(String documentId) {
        if (chroma == null) {
            return Optional.empty();
        }
        try {
            var result = chroma.getByWhere(collectionName,
                    Map.of("id", documentId), null, null, List.of());
            return Optional.of(!result.ids().isEmpty());
        } catch (RuntimeException e) {
            log.warn("查询向量库文档 {} 失败：{}", documentId, e.getMessage());
            return Optional.empty();
        }
    }
}
