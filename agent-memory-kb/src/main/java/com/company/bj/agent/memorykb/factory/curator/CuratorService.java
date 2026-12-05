package com.company.bj.agent.memorykb.factory.curator;

import com.company.bj.agent.memorykb.factory.approval.ApprovalService;
import com.company.bj.agent.memorykb.factory.flag.FlagStatus;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlag;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlagRepository;
import com.company.bj.agent.memorykb.factory.item.ItemStatus;
import com.company.bj.agent.memorykb.factory.item.ItemType;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItem;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItemRepository;
import com.company.bj.agent.memorykb.factory.provenance.ProvenanceService;
import com.company.bj.agent.memorykb.factory.provenance.SourceRef;
import com.company.bj.agent.memorykb.factory.trace.AgentTrace;
import com.company.bj.agent.memorykb.factory.trace.AgentTraceRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 策展编排：把一条标记变成一条知识。
 *
 * <p><b>策展是知识库的唯一写入点</b> —— 业务智能体对知识库只读。
 * 这条纪律靠装配隔离保证（见 design.md D1）：本类的写入方法只被策展能力调用，
 * 业务智能体的工具集合里不出现任何写工具。
 *
 * <p><b>三个来源，缺一不可</b>（见 spec「策展按三个来源判断如何修复」）：
 * <ul>
 *   <li>缺口标记 —— 「哪里不对」，显式暴露的盲区；</li>
 *   <li>运行轨迹 —— 「当时怎么错的、大家实际怎么用」，隐性用法；</li>
 *   <li>原始信源 —— 「权威怎么说」，修正的依据与出处。</li>
 * </ul>
 *
 * <p><b>信源缺失时宁可不改</b>：标记保持待处理并记录缺失事实。
 * 「先改了再说」是错误自我强化的起点。
 */
public class CuratorService {

    private static final Logger log = LoggerFactory.getLogger(CuratorService.class);

    /** 缺口标记仓储。 */
    private final KnowledgeFlagRepository flags;

    /** 运行轨迹仓储。 */
    private final AgentTraceRepository traces;

    /** 知识条目仓储。 */
    private final KnowledgeItemRepository items;

    /** 策展运行记录仓储。 */
    private final CuratorRunRepository runs;

    /** 信源权威判定服务。 */
    private final ProvenanceService provenance;

    /** 知识正文写入端口，写入向量库。 */
    private final KnowledgeContentWriter contentWriter;

    /** 知识写入器 —— 关系库治理元数据 + 向量库正文的写入执行者。 */
    private final KnowledgeWriter writer;

    /** 审核服务 —— 闸门开启时策展产出待审核方案而非直接写入。 */
    private ApprovalService approvalService;

    /** 审核闸门是否开启。 */
    private boolean approvalGateEnabled;

    /**
     * 装配审核服务 —— 打破审核服务与策展服务之间的循环依赖。
     *
     * <p>装配期由 {@code KnowledgeFactoryConfiguration} 调用。
     * 用 setter 而不是构造器，是因为审核服务反过来依赖策展服务产出的方案，
     * 而策展服务要依赖审核服务走闸门 —— 构造器注入会形成循环。
     *
     * <p>未装配审核服务时视为<b>闸门关闭</b>：行为与阶段一一致，
     * 不因为漏装配就静默地不做写入。
     *
     * @param approvalService 审核服务
     * @param gateEnabled     审核闸门是否开启
     */
    public void attachApprovalService(ApprovalService approvalService, boolean gateEnabled) {
        this.approvalService = approvalService;
        this.approvalGateEnabled = gateEnabled;
    }

    /**
     * 构造策展服务。
     *
     * @param flags       标记仓储
     * @param traces      轨迹仓储
     * @param items       条目仓储
     * @param runs        运行记录仓储
     * @param provenance  信源服务
     * @param contentWriter 知识正文写入端口，写入向量库
     */
    public CuratorService(KnowledgeFlagRepository flags, AgentTraceRepository traces,
                          KnowledgeItemRepository items, CuratorRunRepository runs,
                          ProvenanceService provenance, KnowledgeContentWriter contentWriter) {
        this.flags = flags;
        this.traces = traces;
        this.items = items;
        this.runs = runs;
        this.provenance = provenance;
        this.contentWriter = contentWriter;
        this.writer = new KnowledgeWriter(items, flags, provenance, contentWriter);
    }

    /**
     * 策展一批待处理标记 —— 一次处理一条（见 design.md D7）。
     *
     * <p>阶段一不做批量归纳：单条处理足以验证闭环能转，且失败时容易定位。
     *
     * @param limit 本次最多处理的标记数
     * @return 策展运行记录
     */
    public CuratorRun curatePending(int limit) {
        String runId = UUID.randomUUID().toString();
        CuratorRun run = CuratorRun.started(runId, Instant.now(), approvalGateEnabled);
        runs.save(run);

        List<KnowledgeFlag> pending = flags.findByStatus(FlagStatus.PENDING);
        List<String> processedFlags = new ArrayList<>();
        List<String> updatedKnowledge = new ArrayList<>();
        CuratorRun.RunStatus status = CuratorRun.RunStatus.SUCCESS;

        int budget = Math.max(0, limit);
        for (KnowledgeFlag flag : pending) {
            if (processedFlags.size() >= budget) {
                break;
            }
            try {
                CuratorOutcome outcome = curateOne(flag);
                processedFlags.add(flag.id());
                updatedKnowledge.addAll(outcome.updatedItemIds());
                if (outcome.status() != CuratorRun.RunStatus.SUCCESS) {
                    status = CuratorRun.RunStatus.PARTIAL;
                }
            } catch (RuntimeException e) {
                // 一条标记处理失败不该让整批中断 —— 标记保持待处理，下轮重来
                log.warn("策展处理标记 {} 失败：{}", flag.id(), e.getMessage());
                processedFlags.add(flag.id());
                status = CuratorRun.RunStatus.PARTIAL;
            }
        }

        CuratorRun finished = run.finished(Instant.now(), processedFlags, updatedKnowledge, status);
        runs.save(finished);
        return finished;
    }

    /**
     * 策展一条标记。
     *
     * <p><b>审核闸门开启时只产出待审核方案，不写知识库</b>：
     * 写入知识库只发生在「批准」这个动作上（见阶段二 design.md D1）。
     * 闸门关闭时走与阶段一完全等价的路径（见 design.md D6）。
     *
     * @param flag 待处理的标记
     * @return 处理结果
     */
    public CuratorOutcome curateOne(KnowledgeFlag flag) {
        // 来源二：运行轨迹 —— 缺失时轨迹洞察为空，但不阻断（轨迹缺失只是少一层信息）
        String traceInsight = readTraceInsight(flag);

        // 来源三：原始信源 —— 缺失时宁可不改
        Optional<String> source = findAuthoritativeSource(flag);
        if (source.isEmpty()) {
            log.info("标记 {} 没有权威信源，保持待处理", flag.id());
            return CuratorOutcome.skipped(flag.id(), "缺少权威原始信源");
        }

        CurationPlan plan = buildPlan(flag, source.get(), traceInsight);
        if (!plan.executable()) {
            log.info("标记 {} 的策展方案缺少权威溯源，保持待处理", flag.id());
            return CuratorOutcome.skipped(flag.id(), "方案缺少权威溯源");
        }

        // 审核闸门开启 → 产出待审核方案，知识库不被修改。
        // 闸门关闭 → 直接写入，路径与阶段一一致。
        if (approvalGateEnabled) {
            String submitted = approvalService.submit(flag.id(), plan.title(), plan.content(),
                    source.get(), flag.traceId());
            return CuratorOutcome.submitted(flag.id(), submitted);
        }

        // 写入顺序：先关系库（拿到条目 id 与版本），后向量库（正文与向量）。
        // 见阶段一 design.md D2 —— 两套存储的关联靠这个顺序建立。
        KnowledgeItem item = writeKnowledgeItem(plan);
        writeVectorContent(plan, item);

        flags.updateStatus(flag.id(), FlagStatus.RESOLVED);
        return CuratorOutcome.succeeded(flag.id(), List.of(item.id()));
    }

    /**
     * 从运行轨迹里读使用习惯摘要。
     *
     * <p>轨迹承载「大家实际怎么用」这一层隐性知识 —— 缺了它，
     * 策展写出的技能会脱离实际。
     *
     * @param flag 待处理的标记
     * @return 轨迹洞察摘要，无轨迹时为空字符串
     */
    private String readTraceInsight(KnowledgeFlag flag) {
        if (flag.traceId() == null || flag.traceId().isBlank()) {
            return "";
        }
        Optional<AgentTrace> trace = traces.findById(flag.traceId());
        if (trace.isEmpty()) {
            return "";
        }
        List<String> toolNames = new ArrayList<>();
        for (var step : trace.get().steps()) {
            toolNames.add(step.toolName());
        }
        return "实际调用序列：" + String.join(" → ", toolNames);
    }

    /**
     * 找出该标记对应的权威信源。
     *
     * @param flag 待处理的标记
     * @return 权威信源标识，无权威信源时为空
     */
    private Optional<String> findAuthoritativeSource(KnowledgeFlag flag) {
        // 以标记的描述作为主题去登记过的信源里找。
        // 阶段一的信源注册是显式的：部署方登记「哪个信源是权威的」，
        // 策展按主题匹配到它。
        String topic = flag.description();
        Optional<String> found = provenance.findAuthoritativeSourceFor(topic);
        if (found.isPresent()) {
            return found;
        }
        // 退化路径：若登记里恰好只有一个权威信源，就用它 ——
        // 阶段一的信源数量少，这样能跑通闭环；阶段三会补更精确的匹配。
        List<String> authoritative = provenance.authoritativeSourceIds();
        return authoritative.size() == 1 ? Optional.of(authoritative.get(0)) : Optional.empty();
    }

    /**
     * 构造策展方案。
     *
     * @param flag         待处理的标记
     * @param sourceId     权威信源标识
     * @param traceInsight 轨迹洞察
     * @return 策展方案
     */
    private CurationPlan buildPlan(KnowledgeFlag flag, String sourceId, String traceInsight) {
        String title = flag.description();
        String content = flag.suggestion() == null || flag.suggestion().isBlank()
                ? "依据权威信源补充的知识：" + flag.description()
                : flag.suggestion();
        ItemType type = flag.issueType() == com.company.bj.agent.memorykb.factory.flag.IssueType.MISSING
                ? ItemType.DOMAIN
                : ItemType.DOMAIN;
        List<SourceRef> refs = List.of(
                provenance.cite(sourceId, flag.description(), Instant.now()));
        return CurationPlan.of(flag, title, content, type, refs, traceInsight);
    }

    /**
     * 写入知识条目的治理元数据（关系库）。
     *
     * @param plan 策展方案
     * @return 写入的条目
     */
    private KnowledgeItem writeKnowledgeItem(CurationPlan plan) {
        Instant now = Instant.now();
        String documentId = "kf-" + UUID.randomUUID();
        KnowledgeItem item;
        if (plan.createsNewItem()) {
            item = KnowledgeItem.draft(UUID.randomUUID().toString(), documentId, plan.itemType(),
                    plan.title(), now, plan.sourceRefs(), now);
        } else {
            // 错误类标记：改现有条目。找不到现有条目时按新建处理。
            Optional<KnowledgeItem> existing = items.findLatestByDocumentId(documentId);
            item = existing
                    .map(current -> current.revised(plan.sourceRefs(), now, now)
                            .withStatus(ItemStatus.DRAFT, now))
                    .orElseGet(() -> KnowledgeItem.draft(UUID.randomUUID().toString(), documentId,
                            plan.itemType(), plan.title(), now, plan.sourceRefs(), now));
        }
        items.save(item);
        return item;
    }

    /**
     * 写入知识正文与向量（向量库）。
     *
     * <p>复用既有摄取管线 —— 解析、切片、嵌入、入库一步到位，
     * 不另写一套写向量库的代码（design.md D1：存储检索层零改动）。
     *
     * <p><b>向量库不可用时不阻断治理写入</b>：治理元数据（版本、生效时间、
     * 溯源、状态）已经落库，向量正文可以由后续补偿任务补齐。
     * 反过来 —— 向量写成功但治理元数据失败 —— 才是真正的不一致，
     * 那正是本方法必须排在关系库写入<b>之后</b>的原因（见 design.md D2）。
     *
     * @param plan 策展方案
     * @param item 已写入的条目
     */
    private void writeVectorContent(CurationPlan plan, KnowledgeItem item) {
        if (contentWriter == null) {
            log.info("知识正文写入端口不可用，条目 {} 的向量正文待补偿写入", item.id());
            return;
        }
        contentWriter.write(item.documentId(), plan.title(), plan.content());
    }

    /**
     * 读某条标记关联的运行轨迹洞察。
     *
     * @param flagId 标记标识
     * @return 洞察摘要列表，无轨迹时为空列表
     */
    public List<String> traceInsightsFor(String flagId) {
        return flags.findById(flagId)
                .flatMap(flag -> flag.traceId() == null || flag.traceId().isBlank()
                        ? Optional.<AgentTrace>empty()
                        : traces.findById(flag.traceId()))
                .map(trace -> {
                    List<String> insights = new ArrayList<>();
                    insights.add("会话 " + trace.sessionId() + " 的实际调用序列：");
                    int order = 1;
                    for (var step : trace.steps()) {
                        insights.add(order++ + ". " + step.toolName()
                                + (step.params() == null ? "" : " 参数=" + step.params()));
                    }
                    return insights;
                })
                .orElseGet(List::of);
    }

    /**
     * 取某主题的权威信源内容。
     *
     * @param topic 主题
     * @return 信源内容描述，无权威信源时返回明确的说明
     */
    public String authoritativeSourceContent(String topic) {
        Optional<String> sourceId = provenance.findAuthoritativeSourceFor(topic);
        if (sourceId.isEmpty()) {
            List<String> all = provenance.authoritativeSourceIds();
            if (all.size() == 1) {
                sourceId = Optional.of(all.get(0));
            }
        }
        if (sourceId.isEmpty()) {
            return "没有找到权威原始信源。请保留该标记为待处理，不要自行编造内容。";
        }
        return "权威信源 " + sourceId.get() + " 提供了该主题的权威内容，请据此写入知识。";
    }

    /**
     * 判断当前是否有待处理的缺口标记。
     *
     * <p>调度器用它判断「这次触发值不值得」——
     * 没有待处理标记时不产生空运行记录，否则「策展了多少」失去意义。
     *
     * @return 是否有待处理标记
     */
    public boolean hasPendingFlags() {
        return !flags.findByStatus(FlagStatus.PENDING).isEmpty();
    }

    /**
     * 应用策展方案：按模型给出的标题与正文写入知识库。
     *
     * <p>这是策展轨的<b>写入入口</b> —— 只有策展智能体装配了这个能力，
     * 业务智能体物理上无法调用。
     *
     * @param flagId  标记标识
     * @param title   知识标题
     * @param content 知识正文
     * @param sourceId 权威信源标识
     * @return 写入结果说明
     */
    public String applyCuration(String flagId, String title, String content, String sourceId) {
        Optional<KnowledgeFlag> found = flags.findById(flagId);
        if (found.isEmpty()) {
            return "标记不存在：" + flagId;
        }
        KnowledgeFlag flag = found.get();
        if (!provenance.isAuthoritative(sourceId)) {
            // 信源非权威 —— 宁可不写，也不写入来路不明的结论
            log.info("信源 {} 非权威，标记 {} 保持待处理", sourceId, flagId);
            return "信源 " + sourceId + " 未登记为权威来源，标记保持待处理。";
        }

        // 审核闸门开启时，applyCuration 也只产出待审核方案 ——
        // 写入只发生在「批准」这个动作上（design.md D1）。
        if (approvalGateEnabled && approvalService != null) {
            return approvalService.submit(flagId, title, content, sourceId, flag.traceId());
        }

        List<SourceRef> refs = List.of(
                provenance.cite(sourceId, title, Instant.now()));
        CurationPlan plan = CurationPlan.of(flag, title, content, ItemType.DOMAIN, refs, null);
        KnowledgeItem item = writeKnowledgeItem(plan);
        writeVectorContent(plan, item);
        flags.updateStatus(flagId, FlagStatus.RESOLVED);
        return "已写入知识条目 " + item.id() + "（版本 " + item.version() + "），标记已置为已解决。";
    }
}
