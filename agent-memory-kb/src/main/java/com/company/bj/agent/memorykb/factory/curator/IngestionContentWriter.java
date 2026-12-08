package com.company.bj.agent.memorykb.factory.curator;

import com.company.bj.agent.memorykb.factory.domain.KnowledgeDomain;
import com.company.bj.agent.memorykb.knowledge.ChromaKnowledgeRetriever;
import com.company.bj.agent.memorykb.knowledge.IngestionService;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 基于既有摄取管线的内容写入实现。
 *
 * <p>复用 {@link IngestionService} —— 解析、切片、嵌入、入库一步到位，
 * 不另写一套写向量库的代码（design.md D1：存储检索层零改动）。
 */
public class IngestionContentWriter implements KnowledgeContentWriter {

    private static final Logger log = LoggerFactory.getLogger(IngestionContentWriter.class);

    /** 摄取服务。 */
    private final IngestionService ingestion;

    /**
     * 构造写入实现。
     *
     * @param ingestion 摄取服务
     */
    public IngestionContentWriter(IngestionService ingestion) {
        this.ingestion = ingestion;
    }

    @Override
    public void write(String documentId, String title, String content) {
        write(documentId, title, content, null);
    }

    @Override
    public void write(String documentId, String title, String content, String domainId) {
        if (ingestion == null) {
            log.info("摄取服务不可用，文档 {} 的正文待补偿写入", documentId);
            return;
        }
        // 摄取服务按 documentId + "#" + sequence 派生切片标识，幂等 ——
        // 重复策展同一条目不会让集合记录数增长。
        String fileName = documentId + ".txt";
        byte[] bytes = (title + "\n\n" + content).getBytes(StandardCharsets.UTF_8);
        // 域标识随切片一起入库 —— 检索按域过滤时条件要能下推到向量库
        Map<String, Object> metadata = Map.of(
                ChromaKnowledgeRetriever.METADATA_DOMAIN_ID,
                KnowledgeDomain.normalize(domainId));
        ingestion.ingest(documentId, fileName, bytes, metadata);
    }
}
