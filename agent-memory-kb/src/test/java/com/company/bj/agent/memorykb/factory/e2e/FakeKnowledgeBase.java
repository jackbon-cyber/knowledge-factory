package com.company.bj.agent.memorykb.factory.e2e;

import com.company.bj.agent.memorykb.factory.curator.KnowledgeContentWriter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 模拟向量库 —— 保存正文并支持按关键词检索。
 *
 * <p>刻意做成最简：端到端测试要验证的是<b>闭环行为</b>，
 * 而非向量库的 IO 与相似度算法。
 *
 * <p>抽成独立的顶层类是为了让阶段一与阶段二的端到端测试共用 ——
 * 阶段一的 {@code KnowledgeFactoryLoopIT} 与阶段二的 {@code CurationGateLoopIT}
 * 验证的是同一条闭环的不同环节。
 */
class FakeKnowledgeBase implements KnowledgeContentWriter {

    /** 已写入的正文，按写入顺序排列。 */
    private final Map<String, String> contents = new LinkedHashMap<>();

    @Override
    public void write(String documentId, String title, String content) {
        // 幂等：同一文档重复写入不增加记录数
        contents.put(documentId, title + "\n\n" + content);
    }

    /**
     * 按关键词检索。
     *
     * @param query 查询文本
     * @return 命中的正文列表
     */
    List<String> search(String query) {
        List<String> hits = new ArrayList<>();
        for (String content : contents.values()) {
            if (content.contains("营收") || content.contains("口径")) {
                hits.add(content);
            }
        }
        return hits;
    }

    /**
     * 当前知识库里的记录数。
     *
     * @return 记录数
     */
    int size() {
        return contents.size();
    }
}
