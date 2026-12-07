package com.company.bj.agent.memorykb.factory.item;

import com.company.bj.agent.memorykb.knowledge.KnowledgeVisibility;
import com.company.bj.agent.memorykb.knowledge.model.RetrievedChunk;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 治理可见性实现 —— 依据关系库的治理元数据决定业务轨能看到哪些知识。
 *
 * <p><b>可见 = 已生效 且 当前在效</b>。两个条件缺一不可：
 * <ul>
 *   <li><b>已生效</b> —— 草稿是策展刚产出、还没人签字的内容。
 *       审核批准前它就参与业务轨检索，等于「未经确认的结论对外提供答案」，
 *       这正是阶段二建审核闸门要挡住的事。</li>
 *   <li><b>当前在效</b> —— 生效时间晚于此刻的条目尚未生效；
 *       被新版本替代后归档的条目已不是「当时在效的那一版」。</li>
 * </ul>
 *
 * <p><b>先检索后过滤，而不是检索前取白名单</b>：检索前取白名单要先把
 * 关系库的全部在效文档标识拉出来塞进 Chroma 的 where 条件，
 * 文档多了以后 where 表达式会变得巨大，且 Chroma 的过滤语义对
 * 「不在列表里」的支持也不可靠。先检索后过滤的代价是
 * <b>被过滤掉的命中会占用 topK 名额</b> —— 这是有意的保守取舍：
 * 宁可少给，不可给错。
 *
 * <p><b>命中如何对应到条目</b>：向量库的切片 id 形如
 * {@code documentId#sequence}，而治理侧的关联键是 {@code documentId}。
 * 这里从切片 id 解析出文档标识再去治理表比对。
 */
public class GovernedKnowledgeVisibility implements KnowledgeVisibility {

    /** 切片标识与文档标识之间的分隔符。 */
    public static final String CHUNK_ID_SEPARATOR = "#";

    /** 元数据字段：文档标识。 */
    private static final String METADATA_DOCUMENT_ID = "document_id";

    /** 条目仓储。 */
    private final KnowledgeItemRepository items;

    /** 是否启用过滤。 */
    private final boolean enabled;

    /**
     * 构造治理可见性实现。
     *
     * @param items   条目仓储
     * @param enabled 是否启用过滤
     */
    public GovernedKnowledgeVisibility(KnowledgeItemRepository items, boolean enabled) {
        this.items = items;
        this.enabled = enabled;
    }

    @Override
    public boolean enabled() {
        return enabled;
    }

    @Override
    public List<RetrievedChunk> visible(List<RetrievedChunk> hits) {
        if (!enabled || hits == null || hits.isEmpty()) {
            return hits;
        }
        Set<String> visibleDocumentIds = visibleDocumentIds(Instant.now());
        if (visibleDocumentIds.isEmpty()) {
            // 治理侧一条在效条目都没有 —— 全部不可见。
            // 这里不能「放行全部」：那会让草稿与归档条目重新漏进业务轨。
            return List.of();
        }
        return hits.stream()
                .filter(hit -> visibleDocumentIds.contains(documentIdOf(hit)))
                .toList();
    }

    /**
     * 取某时刻对业务轨可见的文档标识集合。
     *
     * @param at 查询时刻
     * @return 可见的文档标识集合
     */
    public Set<String> visibleDocumentIds(Instant at) {
        Set<String> ids = new LinkedHashSet<>();
        for (KnowledgeItem item : items.findEffectiveAt(at, ItemStatus.ACTIVE)) {
            ids.add(item.documentId());
        }
        return ids;
    }

    /**
     * 从命中切片解析出它所属的文档标识。
     *
     * <p><b>优先取元数据里的 {@code document_id}</b> —— 摄取管线入库时会写入该字段，
     * 它是权威来源。切片 id 解析只作兜底：元数据缺失时，
     * 按 {@code documentId#sequence} 的约定取分隔符之前的部分。
     *
     * <p>两个来源都拿不到时返回 {@code null} —— 该命中无法与治理元数据对应，
     * 属于不可信来源，不予放行。
     *
     * @param hit 命中切片
     * @return 文档标识，解析不出时为 {@code null}
     */
    private String documentIdOf(RetrievedChunk hit) {
        if (hit == null) {
            return null;
        }
        Object metadataDocumentId = hit.metadata().get(METADATA_DOCUMENT_ID);
        if (metadataDocumentId != null && !metadataDocumentId.toString().isBlank()) {
            return metadataDocumentId.toString();
        }
        String chunkId = hit.chunkId();
        if (chunkId == null) {
            return null;
        }
        int separator = chunkId.indexOf(CHUNK_ID_SEPARATOR);
        if (separator < 0) {
            return null;
        }
        String documentId = chunkId.substring(0, separator);
        return documentId.isBlank() ? null : documentId;
    }
}
