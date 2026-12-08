package com.company.bj.agent.memorykb.factory.item;

import com.company.bj.agent.memorykb.factory.approval.CurationProposal;
import com.company.bj.agent.memorykb.factory.approval.CurationProposalRepository;
import com.company.bj.agent.memorykb.factory.approval.PlanStatus;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlag;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlagRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 存量条目迁移服务 —— 把「已审核通过」的知识条目从草稿置为生效。
 *
 * <p><b>为什么需要它</b>：阶段三治理闭环补全之前，没有任何代码把条目推到
 * {@code ACTIVE} —— 条目的状态永远停在 {@code DRAFT}。
 * 业务轨治理过滤一旦打开（{@code KB_GOVERNED_RETRIEVAL_ENABLED=true}），
 * 过滤只放行「已生效且在效」的条目，存量条目全是草稿 →
 * <b>业务轨检索会全部落空</b>。那不是「更安全」，是「不可用」。
 *
 * <p><b>迁移判据（刻意保守，宁可漏迁不可错迁）</b>：
 * <ol>
 *   <li>条目当前状态为草稿；</li>
 *   <li>该条目所属文档有<b>已写入</b>的修复方案（{@code PlanStatus.WRITTEN}）——
 *       即「人批准过且写入成功」；</li>
 *   <li>该文档下没有其他已生效的版本。</li>
 * </ol>
 * 判据 2 与 3 缺一不可：
 * <ul>
 *   <li>只看 1 会把「没人审过的草稿」也迁成生效 —— 那等于绕过审核闸门；</li>
 *   <li>只看 2 会把同文档的旧版本重复置为生效 —— 那等于版本链错乱。</li>
 * </ul>
 *
 * <p><b>方案与条目的关联键是文档标识</b>：方案挂在标记上，条目挂在文档上，
 * 两者之间靠「标记的描述即知识主题 → 主题派生文档标识」这条链连起来
 * （见 {@link KnowledgeDocumentId}）。因此迁移必须沿着同一条链反推，
 * 不能靠标题匹配 —— 标题会随模型的措辞变化。
 *
 * <p><b>审核闸门关闭时的部署另说</b>：那类部署从未产生过审核方案，
 * 条目是策展直接写入的。它们同样停在草稿态，但「写完即生效」正是
 * 闸门关闭时的既定语义（见阶段三 design.md D11）。因此提供
 * {@link Mode#INCLUDE_UNREVIEWED} 模式把这类条目一并迁出 ——
 * 由部署方显式选择，默认不选。
 *
 * <p><b>本服务只做迁移，不改开关</b>：治理过滤开关的开启是部署决策，
 * 不是数据操作。迁移完成后由运维人工确认再打开。
 */
public class LegacyItemMigrationService {

    private static final Logger log = LoggerFactory.getLogger(LegacyItemMigrationService.class);

    /** 条目仓储。 */
    private final KnowledgeItemRepository items;

    /** 标记仓储。 */
    private final KnowledgeFlagRepository flags;

    /** 方案仓储。 */
    private final CurationProposalRepository proposals;

    /**
     * 构造迁移服务。
     *
     * @param items     条目仓储
     * @param flags     标记仓储
     * @param proposals 方案仓储
     */
    public LegacyItemMigrationService(KnowledgeItemRepository items,
            KnowledgeFlagRepository flags, CurationProposalRepository proposals) {
        this.items = items;
        this.flags = flags;
        this.proposals = proposals;
    }

    /**
     * 预览迁移结果 —— 只报告将要做的事，不改任何数据。
     *
     * <p><b>迁移必须先看得见再动手</b>：批量改状态不可逆，
     * 「会改哪些行」不确认就执行，是运维事故的标准剧本。
     *
     * @param mode 迁移模式
     * @return 预览报告
     */
    public MigrationPreview preview(Mode mode) {
        Set<String> approvedDocumentIds = approvedDocumentIds();
        Set<String> activeDocumentIds = new LinkedHashSet<>();
        for (KnowledgeItem active : items.findByStatus(ItemStatus.ACTIVE)) {
            activeDocumentIds.add(active.documentId());
        }

        List<String> toMigrate = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (KnowledgeItem item : items.findByStatus(ItemStatus.DRAFT)) {
            boolean eligible = !activeDocumentIds.contains(item.documentId())
                    && (approvedDocumentIds.contains(item.documentId())
                        || mode == Mode.INCLUDE_UNREVIEWED);
            if (eligible) {
                toMigrate.add(item.id() + " (" + item.documentId() + " v" + item.version() + ")");
            } else if (activeDocumentIds.contains(item.documentId())) {
                skipped.add(item.documentId());
            }
        }
        return new MigrationPreview(toMigrate, skipped,
                items.findByStatus(ItemStatus.DRAFT).size(),
                items.findByStatus(ItemStatus.ACTIVE).size());
    }

    /**
     * 执行迁移 —— 只迁「已审核通过」的条目。
     *
     * @param now 迁移时刻 —— 写入条目的更新时间
     * @return 迁移报告
     */
    public MigrationReport migrate(Instant now) {
        return migrate(now, Mode.REVIEWED_ONLY);
    }

    /**
     * 执行迁移。
     *
     * <p><b>幂等</b>：重复执行不会重复迁移 —— 判据 1 要求条目仍是草稿态，
     * 已迁过的条目不再命中。
     *
     * @param now  迁移时刻 —— 写入条目的更新时间
     * @param mode 迁移模式
     * @return 迁移报告
     */
    public MigrationReport migrate(Instant now, Mode mode) {
        Set<String> approvedDocumentIds = approvedDocumentIds();
        // 已生效的文档标识集合 —— 先取一次，避免在循环里反复全表扫描
        Set<String> activeDocumentIds = new LinkedHashSet<>();
        for (KnowledgeItem active : items.findByStatus(ItemStatus.ACTIVE)) {
            activeDocumentIds.add(active.documentId());
        }

        List<String> migratedIds = new ArrayList<>();
        List<String> skippedDocumentIds = new ArrayList<>();

        for (KnowledgeItem item : items.findByStatus(ItemStatus.DRAFT)) {
            if (!activeDocumentIds.contains(item.documentId())
                    && (approvedDocumentIds.contains(item.documentId())
                        || mode == Mode.INCLUDE_UNREVIEWED)) {
                items.update(item.activated(now));
                migratedIds.add(item.id());
                activeDocumentIds.add(item.documentId());
            } else if (activeDocumentIds.contains(item.documentId())) {
                // 判据 3：同一文档已有生效版本时，本次不动 ——
                // 否则同一文档会出现两个生效版本，「当时在效的是什么」就答错了。
                skippedDocumentIds.add(item.documentId());
            }
        }

        log.info("存量条目迁移完成（模式 {}）：迁出 {} 条，因已有生效版本而跳过 {} 个文档",
                mode, migratedIds.size(), skippedDocumentIds.size());
        return new MigrationReport(migratedIds, skippedDocumentIds,
                items.findByStatus(ItemStatus.ACTIVE).size());
    }

    /**
     * 找出「已审核通过」所对应的文档标识集合。
     *
     * <p>沿「方案 → 参与标记 → 标记描述（主题）→ 文档标识」这条链反推 ——
     * 与写入路径派生文档标识的规则<b>完全一致</b>。
     *
     * @return 文档标识集合
     */
    private Set<String> approvedDocumentIds() {
        Set<String> documentIds = new LinkedHashSet<>();
        for (CurationProposal proposal : proposals.findByStatus(PlanStatus.WRITTEN, WRITTEN_SCAN_LIMIT)) {
            for (String flagId : relatedFlagIds(proposal)) {
                Optional<KnowledgeFlag> found = flags.findById(flagId);
                if (found.isEmpty()) {
                    continue;
                }
                String topic = found.get().description();
                if (topic == null || topic.isBlank()) {
                    continue;
                }
                // 文档标识的派生必须带上标记所属的域 ——
                // 否则非缺省域的条目永远匹配不上「已审核通过」的判据，
                // 迁移会把它当草稿落下（而它其实早已被人批准过）。
                documentIds.add(KnowledgeDocumentId.of(found.get().domainId(), topic));
            }
        }
        return documentIds;
    }

    /**
     * 取方案参与的全部标记标识。
     *
     * <p>优先取参与标记列表；单条方案没有该列表时退回方案自身的标记标识。
     *
     * @param proposal 方案
     * @return 标记标识列表
     */
    private List<String> relatedFlagIds(CurationProposal proposal) {
        if (proposal.relatedFlagIds() != null && !proposal.relatedFlagIds().isEmpty()) {
            return proposal.relatedFlagIds();
        }
        return proposal.flagId() == null ? List.of() : List.of(proposal.flagId());
    }

    /** 扫描已写入方案时的取数上限。 */
    private static final int WRITTEN_SCAN_LIMIT = 10000;

    /**
     * 迁移模式。
     */
    public enum Mode {

        /** 只迁「有已写入方案」的条目 —— 保守默认，认审核记录。 */
        REVIEWED_ONLY,

        /**
         * 连「没有审核方案」的条目一并迁出。
         *
         * <p><b>只适用于审核闸门关闭过的部署</b> —— 那类部署从未产生审核方案，
         * 条目是策展直接写入的，「写完即生效」是闸门关闭时的既定语义。
         * 在闸门开启的部署上用这个模式，等于绕过审核把草稿全部放行。
         */
        INCLUDE_UNREVIEWED
    }

    /**
     * 迁移报告。
     *
     * @param migratedIds         被迁为生效的条目标识
     * @param skippedDocumentIds  因已有生效版本而跳过的文档标识
     * @param activeCount         迁移后的生效条目总数
     */
    public record MigrationReport(List<String> migratedIds,
                                  List<String> skippedDocumentIds,
                                  int activeCount) {
    }

    /**
     * 迁移预览报告。
     *
     * @param toMigrate       将被迁为生效的条目（标识 + 文档 + 版本）
     * @param skipped        因已有生效版本而跳过的文档标识
     * @param draftCount     当前草稿条目总数
     * @param activeCount    当前生效条目总数
     */
    public record MigrationPreview(List<String> toMigrate,
                                   List<String> skipped,
                                   int draftCount,
                                   int activeCount) {
    }
}
