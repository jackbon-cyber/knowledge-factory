package com.company.bj.agent.memorykb.factory.curator;

import com.company.bj.agent.memorykb.factory.approval.ApprovalService;
import com.company.bj.agent.memorykb.factory.domain.KnowledgeDomain;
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
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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

    /** 归纳服务 —— 跨条目归纳的编排者。 */
    private CurationSynthesisService synthesisService;

    /** 是否启用跨条目归纳 —— 见 design.md D2，默认关闭。 */
    private boolean crossItemSynthesisEnabled;

    /** 审核闸门是否开启。 */
    private boolean approvalGateEnabled;

    /** 是否允许单信源退化路径 —— 见 design.md D4，默认关闭。 */
    private boolean allowSingleSourceFallback;

    /**
     * 装配阶段三的版本治理开关。
     *
     * <p>装配期由 {@code KnowledgeFactoryConfiguration} 调用。未装配时按
     * <b>关闭</b>处理 —— 退化路径是兼容期的保险丝，不是默认行为。
     *
     * @param allowSingleSourceFallback 是否允许单信源退化路径
     */
    public void attachVersionGovernance(boolean allowSingleSourceFallback) {
        this.allowSingleSourceFallback = allowSingleSourceFallback;
    }

    /**
     * 装配跨条目归纳能力。
     *
     * <p>装配期由 {@code KnowledgeFactoryConfiguration} 调用。
     * 未装配时按<b>关闭</b>处理 —— 归纳会把多条标记合并成一条知识，
     * 默认开启会让「产出物对应哪个缺口」变得不明确。
     *
     * @param synthesisService      归纳服务
     * @param crossItemSynthesisEnabled 是否启用归纳
     */
    public void attachSynthesisService(CurationSynthesisService synthesisService,
                                       boolean crossItemSynthesisEnabled) {
        this.synthesisService = synthesisService;
        this.crossItemSynthesisEnabled = crossItemSynthesisEnabled;
    }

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
     * 阶段三起，跨条目归纳作为<b>独立入口</b>存在（见 {@link #curateSynthesized()}），
     * 不混进这条单条路径 —— 两套路径混在一起会让「这次产出是单条还是归纳的」
     * 变得不可辨，而产出物必须能追溯到它的来源。
     *
     * @param limit 本次最多处理的标记数
     * @return 策展运行记录
     */
    public CuratorRun curatePending(int limit) {
        List<KnowledgeFlag> pending = flags.findByStatus(FlagStatus.PENDING);
        String runId = UUID.randomUUID().toString();
        CuratorRun run = CuratorRun.started(runId, Instant.now(), approvalGateEnabled,
                collectDomains(pending));
        // 开始时就落库 —— 运行中的记录必须可见，否则进程崩了这次运行就彻底消失
        runs.save(run);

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
     * 收集本批待处理标记覆盖的业务域。
     *
     * <p><b>为什么要记</b>：一次调度批处理跨域标记，运行记录本身不属于某个域；
     * 但「某个域最近一次被策展是什么时候」必须可回答 ——
     * 否则某个域的策展长期没跑，观测视图上看不出来。
     *
     * @param pending 本批待处理标记
     * @return 业务域标识清单，保持首次出现顺序
     */
    private List<String> collectDomains(List<KnowledgeFlag> pending) {
        Set<String> domains = new LinkedHashSet<>();
        for (KnowledgeFlag flag : pending) {
            domains.add(KnowledgeDomain.normalize(flag.domainId()));
        }
        return List.copyOf(domains);
    }

    /**
     * 跨条目归纳 —— 把多条同主题标记汇聚成一条知识。
     *
     * <p><b>这是策展轨相对业务轨的核心增量</b>（见阶段三 design.md D2）。
     * 阶段一走单条处理，知识库增长速度受限于人工策展节奏；
     * 归纳让「多条零散标记」能收敛成「一条可信知识」。
     *
     * <p><b>冲突只记录不裁决</b>：同主题标记给出不同主张时，
     * 记录冲突并跳过该组 —— 裁决交由阶段二的审核闸门承接。
     *
     * <p><b>产出走同一套写入路径</b>（见 design.md D9）：归纳产出的条目
     * 与单条产出的条目共用 {@link KnowledgeWriter}，两套路径必然出现行为分叉。
     *
     * @param limit 本次最多处理的标记组数
     * @return 归纳结果
     */
    public SynthesisRun curateSynthesized(int limit) {
        return curateSynthesized(limit, List.of());
    }

    /**
     * 跨条目归纳 —— 排除已被单条路径处理过的标记。
     *
     * <p><b>为什么需要排除</b>：单条路径处理过的标记，在审核闸门开启时
     * <b>仍是待处理状态</b>（要等人批准）。若归纳路径不排除它们，
     * 同一批标记会被两条路径各处理一次 ——
     * 单条路径产出一个方案，归纳路径又产出一个方案，
     * 审核队列里出现两份重复方案，而知识库里也可能落两份内容。
     *
     * <p><b>归纳优先还是单条优先</b>：调度器先跑单条再跑归纳，
     * 因此单条路径「先到先得」。这是刻意的 —— 单条处理更容易定位失败，
     * 归纳失败时留下的单条方案仍然可审。
     *
     * @param limit            本次最多处理的标记组数
     * @param excludedFlagIds  本次排除的标记标识
     * @return 归纳结果
     */
    public SynthesisRun curateSynthesized(int limit, List<String> excludedFlagIds) {
        if (!crossItemSynthesisEnabled || synthesisService == null) {
            log.info("跨条目归纳未启用，跳过本次归纳");
            return SynthesisRun.disabled();
        }

        Set<String> excluded = excludedFlagIds == null ? Set.of() : Set.copyOf(excludedFlagIds);
        List<KnowledgeFlag> pending = flags.findByStatus(FlagStatus.PENDING).stream()
                .filter(flag -> !excluded.contains(flag.id()))
                .toList();

        // 跨域同名主题：不合并，记为待人工裁决的冲突。
        // 自动裁决需要跨域的权威性排序规则 —— 那是另一个议题。
        List<CurationGrouping.CrossDomainTopic> crossDomainTopics =
                synthesisService.findCrossDomainTopics(pending);
        Set<String> crossDomainTopicNames = new LinkedHashSet<>();
        for (CurationGrouping.CrossDomainTopic crossDomain : crossDomainTopics) {
            crossDomainTopicNames.add(crossDomain.topic());
            log.info("主题 {} 在多个业务域出现（{}），不跨域合并，记为待人工裁决的冲突",
                    crossDomain.topic(), String.join(", ", crossDomain.domains()));
            provenance.recordCrossDomainConflict(crossDomain.topic(),
                    crossDomain.domains(), Instant.now());
        }

        List<CurationSynthesisService.FlagGroup> groups = synthesisService.groupByTopic(pending);

        List<String> processedFlagIds = new ArrayList<>();
        List<String> updatedItemIds = new ArrayList<>();
        List<String> conflictedTopics = new ArrayList<>(crossDomainTopicNames);
        int budget = Math.max(0, limit);

        for (CurationSynthesisService.FlagGroup group : groups) {
            if (group.members().size() < 2) {
                // 单条不归纳 —— 交给单条处理路径
                continue;
            }
            if (processedFlagIds.size() >= budget) {
                break;
            }
            // 跨域同名主题不归纳 —— 分组已按域隔离，所以这里出现的组是
            // 「某一域内部的组」，但该主题在别的域也存在。
            // 各自归纳虽然不产生合并条目，却会让两个域对同一主题各产出一条
            // 口径不同的知识 —— 那仍然是跨域污染，只是形态更隐蔽。
            // 正确做法是都不归纳，交给人裁决。
            if (crossDomainTopicNames.contains(group.topic())) {
                log.info("主题 {} 跨域出现，本轮不归纳，留待人工裁决", group.topic());
                continue;
            }

            // 每条标记都要有权威信源才谈得上归纳
            Map<String, String> sources = resolveSources(group);
            if (sources.size() < group.members().size()) {
                log.info("主题 {} 的标记组中仍有缺信源的标记，本次不归纳", group.topic());
                continue;
            }

            CurationSynthesisService.SynthesisResult result =
                    synthesisService.synthesize(group, sources, Instant.now());
            if (result.status() != CurationSynthesisService.SynthesisStatus.SYNTHESIZED) {
                conflictedTopics.add(group.topic());
                continue;
            }

            String sourceId = sources.get(group.members().get(0).id());
            if (approvalGateEnabled) {
                String submitted = approvalService.submitWithRelatedFlags(
                        result.flagIds(), result.title(), result.content(),
                        sourceId, group.members().get(0).traceId());
                processedFlagIds.addAll(result.flagIds());
                log.info("归纳产出已提交待审核：{}", submitted);
                continue;
            }

            KnowledgeWriter.WriteResult written = writer.writeWithRelatedFlags(
                    result.flagIds(), result.title(), result.content(), sourceId,
                    result.sourceRefs(), result.group().topic(), group.domainId());
            processedFlagIds.addAll(result.flagIds());
            if (written.succeeded()) {
                KnowledgeItem item = written.written().orElseThrow();
                updatedItemIds.add(item.id());
                // 闸门关闭时没有「批准」动作，条目同样须生效 ——
                // 否则「写但不审」会退化成「写完但业务轨看不见」。
                writer.activate(item.id());
            }
        }

        return new SynthesisRun(true, processedFlagIds, updatedItemIds, conflictedTopics);
    }

    /**
     * 解析一组标记各自的权威信源。
     *
     * @param group 标记组
     * @return 标记标识到信源标识的映射，缺信源的标记不在其中
     */
    private Map<String, String> resolveSources(CurationSynthesisService.FlagGroup group) {
        Map<String, String> sources = new LinkedHashMap<>();
        for (KnowledgeFlag flag : group.members()) {
            Optional<String> source = findAuthoritativeSource(flag);
            source.ifPresent(value -> sources.put(flag.id(), value));
        }
        return sources;
    }

    /**
     * 归纳运行结果。
     *
     * @param enabled        归纳是否启用
     * @param processedFlagIds 参与归纳的标记标识
     * @param updatedItemIds 归纳产出写入的条目标识
     * @param conflictedTopics 检出冲突的主题
     */
    public record SynthesisRun(boolean enabled, List<String> processedFlagIds,
                                List<String> updatedItemIds, List<String> conflictedTopics) {

        /**
         * 构造「归纳未启用」的结果。
         *
         * @return 归纳结果
         */
        public static SynthesisRun disabled() {
            return new SynthesisRun(false, List.of(), List.of(), List.of());
        }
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
        // 写入器内部已完成向量正文写入与标记置为已解决，此处不再重复。
        KnowledgeItem item = writeKnowledgeItem(plan);
        // 闸门关闭时没有「批准」动作 —— 条目须直接生效，
        // 否则「写但不审」会退化成「写完但业务轨看不见」（阶段三 design.md D11）。
        writer.activate(item.id());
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
     * <p><b>按主题精确匹配</b>（见阶段三 design.md D4）：标记的描述即主题，
     * 策展按主题找到登记过的权威信源。找不到时默认<b>保持待处理</b> ——
     * 「先改了再说」正是错误自我强化的起点。
     *
     * <p><b>单信源退化路径已被移除</b>：阶段一那条「恰好只有一个权威信源就用它」
     * 的分支会让「主题映射配错了」这件事看起来「好像能跑」，
     * 主题匹配就永远得不到真正验证。迁移期可用
     * {@code KB_ALLOW_SINGLE_SOURCE_FALLBACK} 临时开启。
     *
     * @param flag 待处理的标记
     * @return 权威信源标识，无权威信源时为空
     */
    private Optional<String> findAuthoritativeSource(KnowledgeFlag flag) {
        String topic = flag.description();
        Optional<String> found = provenance.findAuthoritativeSourceFor(topic);
        if (found.isPresent()) {
            return found;
        }
        if (allowSingleSourceFallback) {
            // 兼容期路径：登记里恰好只有一个权威信源时用它。
            List<String> authoritative = provenance.authoritativeSourceIds();
            if (authoritative.size() == 1) {
                log.info("标记 {} 主题 {} 未登记信源，按单信源兼容路径采用 {}",
                        flag.id(), topic, authoritative.get(0));
                return Optional.of(authoritative.get(0));
            }
        }
        return Optional.empty();
    }

    /**
     * 列出「有标记但找不到权威信源」的待处理标记。
     *
     * <p><b>这是部署检查清单的工具</b> —— 主题到信源的映射没配全时，
     * 策展会把这些标记全部原样留下。这个列表让运维一眼看出
     * 哪些主题还没配信源，而不必去翻日志。
     *
     * @return 缺信源的待处理标记列表
     */
    public List<KnowledgeFlag> pendingFlagsWithoutSource() {
        List<KnowledgeFlag> result = new ArrayList<>();
        for (KnowledgeFlag flag : flags.findByStatus(FlagStatus.PENDING)) {
            if (findAuthoritativeSource(flag).isEmpty()) {
                result.add(flag);
            }
        }
        return result;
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
     * <p><b>走 {@link KnowledgeWriter} 这条唯一写入路径</b>（见 ADR-001 D9）：
     * 版本链的建立、旧版本归档、状态流转都在写入器里完成。
     * 这里若自己拼装条目，「单条处理」与「跨条目归纳」两条路径
     * 就会写出行为不一致的数据 —— 分叉出的 bug 只会出现在其中一条上。
     *
     * <p><b>主题即文档标识</b>：标记的描述就是知识主题，
     * 同一主题的多次策展落到同一条文档，版本链随之成立。
     *
     * @param plan 策展方案
     * @return 写入的条目
     */
    private KnowledgeItem writeKnowledgeItem(CurationPlan plan) {
        KnowledgeWriter.WriteResult result = writer.writeWithRelatedFlags(
                List.of(plan.flag().id()), plan.title(), plan.content(),
                plan.sourceRefs().get(0).sourceId(), plan.sourceRefs(), plan.flag().description());
        if (!result.succeeded()) {
            throw new IllegalStateException(result.message());
        }
        KnowledgeItem item = result.written().orElseThrow();
        // 审核闸门关闭时没有「批准」动作，但条目仍须生效 ——
        // 闸门关掉的本意是「写但不审」，不是「写完但谁也看不见」。
        // 闸门开启时条目在批准那一刻才生效（见 ApprovalService.writeToKnowledge）。
        writer.activate(item.id());
        // 写入器已把标记置为已解决，调用方不再重复置状态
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
     * 查询在给定时刻生效的知识条目。
     *
     * <p>「回答正确不代表引用正确」—— 一条知识被新版本替代后，
     * 旧版本若仍能被检索到，业务智能体会拿着过期结论继续干活。
     * 本入口按生效时间返回「当时在效的那一版」。
     *
     * @param at 查询时刻
     * @return 在该时刻生效的条目列表
     */
    public List<KnowledgeItem> effectiveItemsAt(java.time.Instant at) {
        return items.findEffectiveAt(at);
    }

    /**
     * 查询在给定时刻生效且已确认可用的条目。
     *
     * @param at 查询时刻
     * @return 生效且状态为生效的条目列表
     */
    public List<KnowledgeItem> activeEffectiveItemsAt(java.time.Instant at) {
        return items.findEffectiveAt(at, ItemStatus.ACTIVE);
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
        return "已写入知识条目 " + item.id() + "（版本 " + item.version() + "），标记已置为已解决。";
    }
}
