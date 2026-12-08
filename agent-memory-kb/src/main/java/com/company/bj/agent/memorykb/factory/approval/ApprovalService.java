package com.company.bj.agent.memorykb.factory.approval;

import com.company.bj.agent.memorykb.factory.curator.KnowledgeWriter;
import com.company.bj.agent.memorykb.factory.flag.FlagStatus;
import com.company.bj.agent.memorykb.factory.domain.KnowledgeDomain;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlag;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlagRepository;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItem;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 策展审核服务 —— 知识库写入的人工闸门。
 *
 * <p><b>为什么写入前必须有人签字</b>（见 design.md D1）：
 * 阶段一「单条处理 + 人工触发」的安全前提是<b>有人盯着</b>。
 * 一旦上调度，这个前提就不成立 —— 没人盯着的时候，
 * 模型把错误内容写进知识库并开始对外提供检索，错误的自我强化就自动化了。
 *
 * <p><b>闸门关闭时不是「不写」，而是「写但不审」</b>：
 * 这个区别必须体现在数据上 —— 运行记录里有闸门状态字段，
 * 否则事后无法回答「这条错知识是怎么进来的」。
 *
 * <p>本服务只做<b>审核流转</b>，不直接写知识库 ——
 * 实际写入委托给 {@link CuratorService}，保持「知识库唯一写入点」不变。
 */
public class ApprovalService {

    private static final Logger log = LoggerFactory.getLogger(ApprovalService.class);

    /** 方案仓储。 */
    private final CurationProposalRepository proposals;

    /** 审核记录仓储。 */
    private final CurationApprovalRepository approvals;

    /** 标记仓储 —— 批准后要把标记置为已解决。 */
    private final KnowledgeFlagRepository flags;

    /** 知识写入器 —— 实际的写入动作委托给它，保持「知识库唯一写入点」不变。 */
    private final KnowledgeWriter writer;

    /** 审核闸门是否开启。 */
    private final boolean gateEnabled;

    /**
     * 构造审核服务。
     *
     * @param proposals   方案仓储
     * @param approvals   审核记录仓储
     * @param flags       标记仓储
     * @param writer      知识写入器
     * @param gateEnabled 审核闸门是否开启
     */
    public ApprovalService(CurationProposalRepository proposals, CurationApprovalRepository approvals,
            KnowledgeFlagRepository flags, KnowledgeWriter writer, boolean gateEnabled) {
        this.proposals = proposals;
        this.approvals = approvals;
        this.flags = flags;
        this.writer = writer;
        this.gateEnabled = gateEnabled;
    }

    /**
     * 提交一条待审核的修复方案。
     *
     * <p><b>同一标记不重复排队</b>：该标记已有未终结的方案时，
     * 不再产出新方案 —— 否则每次调度都会为同一条标记再造一个方案，
     * 审核队列会被垃圾淹没（见 design.md D5）。
     *
     * @param flagId   关联的标记标识
     * @param title    方案标题
     * @param content  方案正文
     * @param sourceId 引用的权威信源标识，可为空
     * @param traceId  引用的运行轨迹标识，可为空
     * @return 提交结果说明
     */
    public String submit(String flagId, String title, String content,
            String sourceId, String traceId) {
        return submitWithRelatedFlags(List.of(flagId), title, content, sourceId, traceId);
    }

    /**
     * 提交一条待审核的修复方案 —— 显式指定参与归纳的全部标记标识。
     *
     * <p><b>跨条目归纳专用</b>：方案携带参与归纳的各条标记标识，
     * 让审核者能看到「这条知识覆盖了哪几个缺口」——
     * 归纳产出比单条产出覆盖面更大，审核时必须能看到全貌，
     * 否则审核者只能对一个标记签字，实际放行的是合并后的知识。
     *
     * @param flagIds  参与归纳的标记标识
     * @param title    方案标题
     * @param content  方案正文
     * @param sourceId 引用的权威信源标识，可为空
     * @param traceId  引用的运行轨迹标识，可为空
     * @return 提交结果说明
     */
    public String submitWithRelatedFlags(List<String> flagIds, String title, String content,
            String sourceId, String traceId) {
        return submitWithRelatedFlags(flagIds, title, content, sourceId, traceId, null);
    }

    /**
     * 提交一条待审核的修复方案 —— 显式指定业务域。
     *
     * <p><b>域从参与标记上取</b>：标记是上报时确定归属的，比调用方传参可靠 ——
     * 传参可能漏、可能错，而标记上的域是入库时写死的。
     *
     * @param flagIds  参与归纳的标记标识
     * @param title    方案标题
     * @param content  方案正文
     * @param sourceId 引用的权威信源标识，可为空
     * @param traceId  引用的运行轨迹标识，可为空
     * @param domainId 所属业务域标识，可为 {@code null}（从标记上取）
     * @return 提交结果说明
     */
    public String submitWithRelatedFlags(List<String> flagIds, String title, String content,
            String sourceId, String traceId, String domainId) {
        if (flagIds == null || flagIds.isEmpty()) {
            return "提交被拒绝：关联标记标识不能为空。";
        }
        // 方案的关联标记以第一条为准 —— 方案在表里只有一列 flag_id，
        // 其余参与标记记在 related_flag_ids 里。
        String primaryFlagId = flagIds.get(0);
        if (title == null || title.isBlank() || content == null || content.isBlank()) {
            return "提交被拒绝：方案标题与正文不能为空。";
        }
        Optional<KnowledgeFlag> primaryFlag = flags.findById(primaryFlagId);
        if (primaryFlag.isEmpty()) {
            return "提交被拒绝：标记不存在 " + primaryFlagId + "。";
        }
        if (hasOpenProposal(primaryFlagId)) {
            return "标记 " + primaryFlagId + " 已有待审核的方案，本次不重复排队。";
        }

        // 域标识以标记为准 —— 标记是上报时确定归属的，比调用方传参可靠。
        // 只有当标记本身落在缺省域（说明上报时没明确分域）时，
        // 才让调用方传参补位；否则调用方传错域会把知识写到别的域去。
        String flagDomain = KnowledgeDomain.normalize(primaryFlag.get().domainId());
        String effectiveDomain = KnowledgeDomain.isDefault(flagDomain)
                ? KnowledgeDomain.normalize(domainId)
                : flagDomain;

        CurationProposal proposal = CurationProposal.pendingReview(
                UUID.randomUUID().toString(), primaryFlagId, effectiveDomain,
                title, content, sourceId, traceId, Instant.now(), flagIds);
        proposals.save(proposal);

        if (!gateEnabled) {
            // 闸门关闭：写但不审。走与阶段一完全等价的路径（design.md D6）。
            String writeResult = writeToKnowledge(proposal);
            return "审核闸门处于关闭状态，方案已直接写入知识库。" + writeResult;
        }
        return "方案 " + proposal.id() + " 已提交待审核，尚未写入知识库。";
    }

    /**
     * 批准一条待审核方案 —— 触发知识库写入并把标记置为已解决。
     *
     * @param proposalId 方案标识
     * @param reviewer   审核者标识
     * @param reason     审核理由
     * @return 审核结果说明
     */
    public String approve(String proposalId, String reviewer, String reason) {        Optional<CurationProposal> found = proposals.findById(proposalId);
        if (found.isEmpty()) {
            return "审核失败：方案不存在 " + proposalId + "。";
        }
        CurationProposal proposal = found.get();
        if (proposal.status() != PlanStatus.PENDING_REVIEW) {
            return "审核失败：方案 " + proposalId + " 当前状态为 "
                    + proposal.status() + "，不在待审核状态。";
        }
        if (reviewer == null || reviewer.isBlank()) {
            return "审核失败：审核者不能为空。";
        }

        approvals.append(CurationApproval.of(UUID.randomUUID().toString(), proposalId,
                ApprovalDecision.APPROVED, reviewer, Instant.now(), reason));
        proposals.save(proposal.approve());

        String writeResult = writeToKnowledge(proposal);
        return "方案 " + proposalId + " 已批准。" + writeResult;
    }

    /**
     * 驳回一条待审核方案 —— 不写知识库，方案内容保留可再次提交。
     *
     * @param proposalId 方案标识
     * @param reviewer   审核者标识
     * @param reason     驳回理由
     * @return 审核结果说明
     */
    public String reject(String proposalId, String reviewer, String reason) {
        Optional<CurationProposal> found = proposals.findById(proposalId);
        if (found.isEmpty()) {
            return "审核失败：方案不存在 " + proposalId + "。";
        }
        CurationProposal proposal = found.get();
        if (proposal.status() != PlanStatus.PENDING_REVIEW) {
            return "审核失败：方案 " + proposalId + " 当前状态为 "
                    + proposal.status() + "，不在待审核状态。";
        }
        if (reviewer == null || reviewer.isBlank()) {
            return "审核失败：审核者不能为空。";
        }

        approvals.append(CurationApproval.of(UUID.randomUUID().toString(), proposalId,
                ApprovalDecision.REJECTED, reviewer, Instant.now(), reason));
        proposals.save(proposal.reject());
        // 方案内容与依据全部保留，可修正后再次提交（design.md D5）
        return "方案 " + proposalId + " 已驳回，知识库未被修改。方案内容已保留，可修正后再次提交。";
    }

    /**
     * 把被驳回的方案重新提交审核。
     *
     * @param proposalId 方案标识
     * @return 提交结果说明
     */
    public String resubmit(String proposalId) {
        Optional<CurationProposal> found = proposals.findById(proposalId);
        if (found.isEmpty()) {
            return "提交被拒绝：方案不存在 " + proposalId + "。";
        }
        CurationProposal proposal = found.get();
        if (proposal.status() != PlanStatus.REJECTED) {
            return "提交被拒绝：方案 " + proposalId + " 当前状态为 "
                    + proposal.status() + "，只有已驳回的方案可以再次提交。";
        }
        proposals.save(proposal.resubmit());
        return "方案 " + proposalId + " 已重新提交待审核。";
    }

    /**
     * 查询待审核的方案队列，按提交时间升序。
     *
     * @param limit 返回条数上限
     * @return 待审核方案列表
     */
    public List<CurationProposal> pendingQueue(int limit) {
        return proposals.findByStatus(PlanStatus.PENDING_REVIEW, limit);
    }

    /**
     * 查询待审核的方案队列 —— 按业务域隔离。
     *
     * <p><b>审核者可以只审某个域</b>：不同业务域的方案规范不同，
     * 混在一起审核者无从下手。
     *
     * <p><b>但「漏审」必须能被看见</b>：按域过滤会让没被看的域的方案一直躺着，
     * 所以「某域的待审数量」必须能被观测 ——
     * 否则「漏审」就变成了「看不见」（见 MultiDomainGovernanceView）。
     *
     * @param limit    返回条数上限
     * @param domainId 业务域标识；为 {@code null} 或空白时返回全部域
     * @return 待审核方案列表
     */
    public List<CurationProposal> pendingQueue(int limit, String domainId) {
        return proposals.findByStatusAndDomain(PlanStatus.PENDING_REVIEW, limit, domainId);
    }

    /**
     * 按标记标识反查方案。
     *
     * @param flagId 标记标识
     * @return 该标记关联的方案列表，无方案时返回空列表
     */
    public List<CurationProposal> findByFlagId(String flagId) {
        return proposals.findByFlagId(flagId);
    }

    /**
     * 查询某条方案的全部审核历史。
     *
     * @param proposalId 方案标识
     * @return 审核记录列表
     */
    public List<CurationApproval> approvalHistory(String proposalId) {
        return approvals.findByPlanId(proposalId);
    }

    /**
     * 待审核积压量 —— 审核是否跟得上产出可观测。
     *
     * @return 待审核方案数量
     */
    public long pendingBacklog() {
        return proposals.countByStatus(PlanStatus.PENDING_REVIEW);
    }

    /**
     * 审核闸门当前是否开启。
     *
     * @return 是否开启
     */
    public boolean isGateEnabled() {
        return gateEnabled;
    }

    /**
     * 该标记是否已有未终结的方案。
     *
     * @param flagId 标记标识
     * @return 是否有未终结方案
     */
    private boolean hasOpenProposal(String flagId) {
        return proposals.findByFlagId(flagId).stream()
                .anyMatch(proposal -> proposal.status().isOpen());
    }

    /**
     * 把方案写入知识库。
     *
     * <p>写入失败时方案停在「写入失败」状态且<b>不丢</b>，可重试。
     *
     * @param proposal 方案
     * @return 写入结果说明
     */
    private String writeToKnowledge(CurationProposal proposal) {
        String sourceId = proposal.sourceId();
        if (sourceId == null || sourceId.isBlank()) {
            proposals.save(proposal.markWriteFailed("方案没有权威信源引用，拒绝写入"));
            return "方案缺少权威信源引用，知识库未被修改。";
        }
        try {
            KnowledgeWriter.WriteResult result = writer.writeWithRelatedFlags(
                    proposal.relatedFlagIds(), proposal.title(),
                    proposal.content(), sourceId, null, resolveTopic(proposal),
                    proposal.domainId());
            if (result.succeeded()) {
                proposals.save(proposal.markWritten(Instant.now()));
                // 批准 = 确认可用 —— 条目在这一刻从草稿转为生效，
                // 才开始参与业务轨的检索（见阶段三 design.md D11）。
                //
                // 闸门关闭时同样激活：那条路径没有「批准」动作，
                // 若不激活，条目会永远停在草稿态而对业务轨不可见 ——
                // 闸门关掉的本意是「写但不审」，不是「写完但谁也看不见」。
                KnowledgeItem written = result.written().orElseThrow();
                writer.activate(written.id());
                // 参与归纳的全部标记都要置为已解决 ——
                // 只置第一条会让其余标记永远停留在待处理队列里。
                for (String flagId : proposal.relatedFlagIds()) {
                    flags.updateStatus(flagId, FlagStatus.RESOLVED);
                }
                return result.message();
            }
            // 写入侧拒绝了写入（如信源非权威）—— 方案保留待重试
            proposals.save(proposal.markWriteFailed(result.message()));
            return result.message();
        } catch (RuntimeException e) {
            log.warn("方案 {} 写入知识库失败：{}", proposal.id(), e.getMessage());
            proposals.save(proposal.markWriteFailed("写入知识库时发生异常：" + e.getMessage()));
            return "写入知识库失败：" + e.getMessage() + "。方案已保留，可重试。";
        }
    }

    /**
     * 解析方案对应的知识主题。
     *
     * <p><b>主题取首条参与标记的描述</b> —— 那是策展分组时用的键，
     * 也是「这条知识讲什么」的原始指称。用标题代替是不行的：
     * 标题会随模型的措辞变化，而主题必须稳定，否则同一主题的两次策展
     * 会落到两条不同文档上，版本链断掉。
     *
     * <p>标记查不到时回退到标题 —— 宁可让标识退化，也不能让写入失败。
     *
     * @param proposal 方案
     * @return 知识主题
     */
    private String resolveTopic(CurationProposal proposal) {
        for (String flagId : proposal.relatedFlagIds()) {
            Optional<KnowledgeFlag> found = flags.findById(flagId);
            if (found.isPresent()) {
                return found.get().description();
            }
        }
        return proposal.title();
    }
}
