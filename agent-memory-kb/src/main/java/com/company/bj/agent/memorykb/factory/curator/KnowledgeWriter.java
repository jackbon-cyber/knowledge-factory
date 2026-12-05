package com.company.bj.agent.memorykb.factory.curator;

import com.company.bj.agent.memorykb.factory.flag.FlagStatus;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlagRepository;
import com.company.bj.agent.memorykb.factory.item.ItemType;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItem;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItemRepository;
import com.company.bj.agent.memorykb.factory.provenance.ProvenanceService;
import com.company.bj.agent.memorykb.factory.provenance.SourceRef;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 知识写入器 —— 关系库治理元数据 + 向量库正文的写入执行者。
 *
 * <p><b>为什么单独抽出来</b>：阶段二的审核闸门需要「批准后写入」，
 * 而策展服务本身也需要「闸门关闭时直接写入」。两者共用同一段写入逻辑。
 * 若把写入逻辑留在 {@link CuratorService} 里，审核服务就得反过来依赖策展服务，
 * 而策展服务又要依赖审核服务来走闸门 —— 形成<b>循环依赖</b>，
 * Spring 装配时直接失败。
 *
 * <p>抽出写入器后依赖是单向的：
 * <pre>
 *   CuratorService ──┬──&gt; KnowledgeWriter
 *                    └──&gt; ApprovalService ──&gt; KnowledgeWriter
 * </pre>
 *
 * <p><b>知识库的唯一写入点仍然是这里</b>：业务智能体物理上拿不到这个组件，
 * 写入纪律（阶段一 D7）不受影响。
 */
public class KnowledgeWriter {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeWriter.class);

    /** 条目仓储。 */
    private final KnowledgeItemRepository items;

    /** 标记仓储。 */
    private final KnowledgeFlagRepository flags;

    /** 信源服务。 */
    private final ProvenanceService provenance;

    /** 知识正文写入端口。 */
    private final KnowledgeContentWriter contentWriter;

    /**
     * 构造写入器。
     *
     * @param items        条目仓储
     * @param flags        标记仓储
     * @param provenance   信源服务
     * @param contentWriter 知识正文写入端口
     */
    public KnowledgeWriter(KnowledgeItemRepository items, KnowledgeFlagRepository flags,
            ProvenanceService provenance, KnowledgeContentWriter contentWriter) {
        this.items = items;
        this.flags = flags;
        this.provenance = provenance;
        this.contentWriter = contentWriter;
    }

    /**
     * 按信源与正文写入知识库，并把标记置为已解决。
     *
     * <p><b>信源非权威时不写入</b> —— 宁可不改，也不写入来路不明的结论。
     *
     * @param flagId   标记标识
     * @param title    知识标题
     * @param content  知识正文
     * @param sourceId 权威信源标识
     * @return 写入结果
     */
    public WriteResult write(String flagId, String title, String content, String sourceId) {
        if (!provenance.isAuthoritative(sourceId)) {
            log.info("信源 {} 非权威，标记 {} 保持待处理", sourceId, flagId);
            return WriteResult.rejected("信源 " + sourceId + " 未登记为权威来源，标记保持待处理。");
        }

        List<SourceRef> refs = List.of(provenance.cite(sourceId, title, Instant.now()));

        // 写入顺序：先关系库（拿到条目 id 与版本），后向量库（正文与向量）。
        // 见阶段一 design.md D2 —— 两套存储的关联靠这个顺序建立。
        Instant now = Instant.now();
        String documentId = "kf-" + UUID.randomUUID();
        KnowledgeItem item = KnowledgeItem.draft(UUID.randomUUID().toString(), documentId,
                ItemType.DOMAIN, title, now, refs, now);
        items.save(item);
        writeVectorContent(documentId, title, content, item);

        flags.updateStatus(flagId, FlagStatus.RESOLVED);
        return WriteResult.written(item);
    }

    /**
     * 写入知识正文与向量（向量库）。
     *
     * <p>复用既有摄取管线 —— 解析、切片、嵌入、入库一步到位，
     * 不另写一套写向量库的代码（阶段一 design.md D1：存储检索层零改动）。
     *
     * <p><b>向量库不可用时不阻断治理写入</b>：治理元数据（版本、生效时间、
     * 溯源、状态）已经落库，向量正文可以由后续补偿任务补齐。
     * 反过来 —— 向量写成功但治理元数据失败 —— 才是真正的不一致，
     * 那正是本方法必须排在关系库写入<b>之后</b>的原因。
     *
     * @param documentId 文档标识
     * @param title      标题
     * @param content    正文
     * @param item       已写入的条目
     */
    private void writeVectorContent(String documentId, String title, String content,
            KnowledgeItem item) {
        if (contentWriter == null) {
            log.info("知识正文写入端口不可用，条目 {} 的向量正文待补偿写入", item.id());
            return;
        }
        contentWriter.write(documentId, title, content);
    }

    /**
     * 写入结果。
     *
     * @param written 写入的条目，未写入时为空
     * @param message 结果说明
     */
    public record WriteResult(Optional<KnowledgeItem> written, String message) {

        /**
         * 构造写入成功的结果。
         *
         * @param item 写入的条目
         * @return 写入成功的结果
         */
        public static WriteResult written(KnowledgeItem item) {
            return new WriteResult(Optional.of(item),
                    "已写入知识条目 " + item.id() + "（版本 " + item.version() + "），标记已置为已解决。");
        }

        /**
         * 构造写入被拒绝的结果。
         *
         * @param message 拒绝原因
         * @return 写入被拒绝的结果
         */
        public static WriteResult rejected(String message) {
            return new WriteResult(Optional.empty(), message);
        }

        /**
         * 是否写入成功。
         *
         * @return 是否成功
         */
        public boolean succeeded() {
            return written.isPresent();
        }
    }
}
