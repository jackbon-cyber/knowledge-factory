package com.company.bj.agent.memorykb.factory.curator;

import com.company.bj.agent.memorykb.factory.domain.KnowledgeDomain;
import com.company.bj.agent.memorykb.factory.flag.FlagStatus;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlag;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlagRepository;
import com.company.bj.agent.memorykb.factory.item.ItemType;
import com.company.bj.agent.memorykb.factory.item.KnowledgeDocumentId;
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
        return writeWithRelatedFlags(List.of(flagId), title, content, sourceId, null);
    }

    /**
     * 按信源与正文写入知识库，并把全部参与标记置为已解决。
     *
     * <p><b>跨条目归纳专用</b>（见 design.md D9）：归纳产出的条目与单条产出的
     * 条目走<b>同一段写入逻辑</b> —— 两套路径必然出现行为分叉，
     * 而分叉出的 bug 只会出现在其中一条路径上，极难发现。
     *
     * @param flagIds   参与归纳的标记标识
     * @param title     知识标题
     * @param content   知识正文
     * @param sourceId  权威信源标识
     * @param sourceRefs 溯源引用，可为 {@code null}（此时按 sourceId 生成单条引用）
     * @return 写入结果
     */
    public WriteResult writeWithRelatedFlags(List<String> flagIds, String title, String content,
                                             String sourceId, List<SourceRef> sourceRefs) {
        return writeWithRelatedFlags(flagIds, title, content, sourceId, sourceRefs, null);
    }

    /**
     * 按信源与正文写入知识库，并把全部参与标记置为已解决 —— 显式指定知识主题。
     *
     * <p><b>主题决定文档标识</b>：同一主题的多次策展落到同一条文档，
     * 版本链随之成立（见 {@link KnowledgeDocumentId}）。不传主题时
     * 回退到用标题派生 —— 保证仍是一条可版本化的文档，而不是随机标识。
     *
     * @param flagIds   参与归纳的标记标识
     * @param title     知识标题
     * @param content   知识正文
     * @param sourceId  权威信源标识
     * @param sourceRefs 溯源引用，可为 {@code null}
     * @param topic     知识主题，可为 {@code null}（回退到标题）
     * @return 写入结果
     */
    public WriteResult writeWithRelatedFlags(List<String> flagIds, String title, String content,
                                             String sourceId, List<SourceRef> sourceRefs,
                                             String topic) {
        return writeWithRelatedFlags(flagIds, title, content, sourceId, sourceRefs, topic, null);
    }

    /**
     * 按信源与正文写入知识库 —— 显式指定业务域。
     *
     * <p><b>域标识决定三件事</b>：条目归属哪个域、文档标识怎么派生
     * （域 + 主题，见 {@link KnowledgeDocumentId}）、切片元数据里写哪个域
     * （供检索按域过滤）。
     *
     * <p><b>域从标记取而不是从参数取</b>：标记是上报时确定归属的，
     * 信任标记上的域比信任调用方传参更可靠 —— 传参可能漏、可能错，
     * 而标记是入库时写死的。
     *
     * @param flagIds   参与归纳的标记标识
     * @param title     知识标题
     * @param content   知识正文
     * @param sourceId  权威信源标识
     * @param sourceRefs 溯源引用，可为 {@code null}
     * @param topic     知识主题，可为 {@code null}（回退到标题）
     * @param domainId  业务域标识，可为 {@code null}（回退到标记上的域）
     * @return 写入结果
     */
    public WriteResult writeWithRelatedFlags(List<String> flagIds, String title, String content,
                                             String sourceId, List<SourceRef> sourceRefs,
                                             String topic, String domainId) {
        if (!provenance.isAuthoritative(sourceId)) {
            log.info("信源 {} 非权威，标记 {} 保持待处理", sourceId, flagIds);
            return WriteResult.rejected("信源 " + sourceId + " 未登记为权威来源，标记保持待处理。");
        }

        List<SourceRef> refs = sourceRefs == null || sourceRefs.isEmpty()
                ? List.of(provenance.cite(sourceId, title, Instant.now()))
                : List.copyOf(sourceRefs);

        // 域标识的取用顺序：显式传入 > 标记上的域 > 缺省域。
        String effectiveDomain = resolveDomain(domainId, flagIds);

        // 写入顺序：先关系库（拿到条目 id 与版本），后向量库（正文与向量）。
        // 见阶段一 design.md D2 —— 两套存储的关联靠这个顺序建立。
        Instant now = Instant.now();
        String documentId = KnowledgeDocumentId.of(effectiveDomain,
                topic == null || topic.isBlank() ? title : topic);

        // 同一主题再次策展 = 新版本替代旧版本。
        // 旧版本必须先转归档，否则「当时在效的是什么」这个问题会同时命中两个版本。
        Optional<KnowledgeItem> previous = items.findLatestByDocumentId(documentId);
        previous.ifPresent(old -> items.update(old.archived(now)));

        KnowledgeItem item = previous
                .map(old -> old.revised(refs, now, now))
                .orElseGet(() -> KnowledgeItem.draft(UUID.randomUUID().toString(), documentId,
                        effectiveDomain, ItemType.DOMAIN, title, now, refs, now));
        items.save(item);
        writeVectorContent(documentId, title, content, item);

        for (String flagId : flagIds) {
            flags.updateStatus(flagId, FlagStatus.RESOLVED);
        }
        return WriteResult.written(item);
    }

    /**
     * 解析写入时生效的业务域。
     *
     * <p>取用顺序：显式传入 &gt; 参与标记上的域 &gt; 缺省域。
     * 标记上的域是上报时写死的，比调用方传参可靠 ——
     * 传参可能漏、可能错。
     *
     * @param domainId 显式传入的域标识，可为 {@code null}
     * @param flagIds  参与标记标识
     * @return 生效的业务域标识
     */
    private String resolveDomain(String domainId, List<String> flagIds) {
        if (domainId != null && !domainId.isBlank()) {
            return KnowledgeDomain.normalize(domainId);
        }
        if (flagIds != null) {
            for (String flagId : flagIds) {
                Optional<KnowledgeFlag> found = flags.findById(flagId);
                if (found.isPresent()) {
                    return KnowledgeDomain.normalize(found.get().domainId());
                }
            }
        }
        return KnowledgeDomain.DEFAULT_DOMAIN_ID;
    }

    /**
     * 把一条草稿条目转为生效 —— 审核批准时的动作。
     *
     * <p><b>「批准」即「确认可用」</b>：阶段三 design.md D11 决定
     * 条目状态的推进点落在审核闸门 —— 人在方案上签字的那一刻，
     * 就是确认这条知识可用、可以进业务轨的时刻。因此本方法由
     * {@code ApprovalService} 在批准后调用。
     *
     * <p><b>只推进草稿</b>：已生效的条目重复激活无意义，
     * 已归档的条目不该复活（见 {@link KnowledgeItem#activated}）。
     *
     * @param itemId 条目标识
     * @return 激活后的条目，条目不存在时为空
     */
    public Optional<KnowledgeItem> activate(String itemId) {
        Optional<KnowledgeItem> found = items.findById(itemId);
        if (found.isEmpty()) {
            log.warn("条目 {} 不存在，无法激活", itemId);
            return Optional.empty();
        }
        KnowledgeItem activated = found.get().activated(Instant.now());
        if (activated.status() == found.get().status()) {
            // 状态没变就不必写库 —— 避免无意义的更新时间抖动
            return found;
        }
        items.update(activated);
        log.info("知识条目 {} 已转为生效", itemId);
        return Optional.of(activated);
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
        contentWriter.write(documentId, title, content, item.domainId());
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
