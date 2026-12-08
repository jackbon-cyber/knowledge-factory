package com.company.bj.agent.memorykb.web;

import com.company.bj.agent.memorykb.factory.consistency.ConsistencyAuditor;
import com.company.bj.agent.memorykb.factory.flag.FlagAgingService;
import com.company.bj.agent.memorykb.factory.item.ItemStatus;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItem;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItemRepository;
import com.company.bj.agent.memorykb.factory.item.LegacyItemMigrationService;
import com.company.bj.agent.memorykb.factory.observability.MultiDomainGovernanceView;
import com.company.bj.agent.memorykb.factory.provenance.ProvenanceQueryService;
import com.company.bj.agent.memorykb.web.dto.AgingResultView;
import com.company.bj.agent.memorykb.web.dto.ConsistencyReportView;
import com.company.bj.agent.memorykb.web.dto.DomainBacklogView;
import com.company.bj.agent.memorykb.web.dto.DomainRunStatusView;
import com.company.bj.agent.memorykb.web.dto.KnowledgeItemView;
import com.company.bj.agent.memorykb.web.dto.MigrationPreviewView;
import com.company.bj.agent.memorykb.web.dto.MigrationResultView;
import com.company.bj.agent.memorykb.web.dto.ProvenanceView;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 知识治理的运维接口。
 *
 * <p><b>这是 HTTP 端点，不是 Agent 工具</b> —— 它不装配给任何智能体，
 * 因此不破坏「业务智能体对知识库只读」的纪律（同
 * {@link CurationApprovalController} 的做法）。
 *
 * <p><b>只读为主，写入仅限老化清理</b>：巡检与溯源反查是给人看的，
 * 老化清理是「把明显过时的标记标记为已失效」这一件确定性的维护动作。
 * 任何会改变知识内容的动作都不在这里 —— 那属于审核闸门。
 *
 * <p><b>失败时 HTTP 状态仍是 200</b>：查询不到、向量库不可用这类情况
 * 是<b>业务结果</b>而非协议错误，用 4xx 会让调用方把「查不到」
 * 当成「接口坏了」。
 */
@RestController
@RequestMapping("/api/governance")
public class KnowledgeGovernanceController {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeGovernanceController.class);

    /** 条目仓储。 */
    private final KnowledgeItemRepository items;

    /** 溯源反查服务。 */
    private final ProvenanceQueryService provenance;

    /** 一致性巡检服务。 */
    private final ConsistencyAuditor auditor;

    /** 老化清理服务。 */
    private final FlagAgingService aging;

    /** 存量条目迁移服务。 */
    private final LegacyItemMigrationService migration;

    /** 多域治理观测服务。 */
    private final MultiDomainGovernanceView multiDomainView;

    /**
     * 构造治理运维接口。
     *
     * @param items      条目仓储
     * @param provenance 溯源反查服务
     * @param auditor    一致性巡检服务
     * @param aging      老化清理服务
     * @param migration  存量条目迁移服务
     */
    public KnowledgeGovernanceController(KnowledgeItemRepository items,
            ProvenanceQueryService provenance, ConsistencyAuditor auditor,
            FlagAgingService aging, LegacyItemMigrationService migration) {
        this(items, provenance, auditor, aging, migration, null);
    }

    /**
     * 构造治理运维接口 —— 含多域治理观测。
     *
     * <p><b>标 {@code @Autowired}</b>：本类有两个构造器，
     * Spring 遇到多构造器时无法自行判断该用哪个，必须显式指明。
     *
     * @param items          条目仓储
     * @param provenance     溯源反查服务
     * @param auditor        一致性巡检服务
     * @param aging          老化清理服务
     * @param migration      存量条目迁移服务
     * @param multiDomainView 多域治理观测服务，可为 {@code null}（未装配时端点报不可用）
     */
    @Autowired
    public KnowledgeGovernanceController(KnowledgeItemRepository items,
            ProvenanceQueryService provenance, ConsistencyAuditor auditor,
            FlagAgingService aging, LegacyItemMigrationService migration,
            MultiDomainGovernanceView multiDomainView) {
        this.items = items;
        this.provenance = provenance;
        this.auditor = auditor;
        this.aging = aging;
        this.migration = migration;
        this.multiDomainView = multiDomainView;
    }

    /**
     * 查询按业务域分组的缺口积压。
     *
     * <p><b>为什么必须有这个视图</b>：多域接入后，「哪个域的缺口在堆积」
     * 用全库一个数字是答不出来的 —— 一个域正常、另一个域积压三千条，
     * 全库统计只显示「总数三千」，看不出问题出在哪。
     *
     * @return 各域的积压视图，无积压的域也会出现
     */
    @GetMapping("/domains/backlog")
    public List<DomainBacklogView> domainBacklog() {
        if (multiDomainView == null) {
            // 未装配时明确报「不可用」，而不是返回空列表 ——
            // 空列表会被读成「所有域都没有积压」，那是误导。
            log.warn("多域治理观测未装配，无法提供按域的积压视图");
            throw new IllegalStateException("多域治理观测能力未装配");
        }
        return DomainBacklogView.of(multiDomainView.backlogByDomain(Instant.now()));
    }

    /**
     * 查询某业务域最近一次策展的运行状态。
     *
     * <p><b>「从未策展过」是可区分的</b>：返回 {@code hasRun=false}
     * 与「尚无运行记录」的原因，而不是空指针 ——
     * 「跑了但没产出」与「压根没被调度」要采取的行动完全不同。
     *
     * @param domainId 业务域标识，不传时取缺省域
     * @return 运行状态视图
     */
    @GetMapping("/domains/runs/status")
    public DomainRunStatusView domainRunStatus(@RequestParam(required = false) String domainId) {
        if (multiDomainView == null) {
            log.warn("多域治理观测未装配，无法提供按域的策展运行状态");
            throw new IllegalStateException("多域治理观测能力未装配");
        }
        return DomainRunStatusView.of(multiDomainView.runStatusByDomain(domainId));
    }

    /**
     * 查询某时刻在效的知识条目。
     *
     * <p><b>默认只返回「已生效」的条目</b> —— 草稿与归档对运维视角没有意义，
     * 它们是内部状态。
     *
     * @param at 查询时刻，不传时取当前时刻
     * @return 在效条目列表
     */
    @GetMapping("/items/effective")
    public List<KnowledgeItemView> effectiveItems(@RequestParam(required = false) String at) {
        Instant moment = parseMoment(at);
        List<KnowledgeItemView> views = new ArrayList<>();
        for (KnowledgeItem item : items.findEffectiveAt(moment, ItemStatus.ACTIVE)) {
            views.add(KnowledgeItemView.of(item));
        }
        return views;
    }

    /**
     * 按文档标识查回全部历史版本（含归档）。
     *
     * <p><b>归档不等于删除</b> —— 旧版本必须查得回来，
     * 否则「当时在效的是什么」这个问题就永远答不出来。
     *
     * @param documentId 文档标识
     * @return 版本列表
     */
    @GetMapping("/items/versions")
    public List<KnowledgeItemView> versions(@RequestParam String documentId) {
        List<KnowledgeItemView> views = new ArrayList<>();
        for (KnowledgeItem item : items.findAllVersions(documentId)) {
            views.add(KnowledgeItemView.of(item));
        }
        return views;
    }

    /**
     * 按条目标识反查其信源出处。
     *
     * @param itemId 条目标识
     * @return 溯源查询结果
     */
    @GetMapping("/items/{itemId}/provenance")
    public ProvenanceView provenanceOf(@PathVariable String itemId) {
        return ProvenanceView.of(provenance.lookupByItemId(itemId));
    }

    /**
     * 执行一致性巡检。
     *
     * @return 巡检报告
     */
    @GetMapping("/consistency")
    public ConsistencyReportView consistency() {
        return ConsistencyReportView.of(auditor.audit());
    }

    /**
     * 触发老化标记清理。
     *
     * <p><b>只把待处理的超时标记置为「已失效」</b> —— 不删记录，
     * 也不碰已解决、已忽略的标记（见 {@link FlagAgingService}）。
     *
     * @return 清理结果
     */
    @PostMapping("/flags/aging")
    public AgingResultView cleanAgedFlags() {
        FlagAgingService.AgingResult result = aging.cleanAged(Instant.now());
        return new AgingResultView(result.threshold(), result.count(), result.cleanedIds());
    }

    /**
     * 预览存量条目迁移 —— 只报告将要做的事，不改数据。
     *
     * <p><b>迁移必须先看得见再动手</b>：批量改状态不可逆。
     *
     * @param mode 迁移模式，默认只迁「已审核通过」的条目
     * @return 预览报告
     */
    @GetMapping("/migration/legacy-items")
    public MigrationPreviewView previewLegacyMigration(
            @RequestParam(required = false) String mode) {
        LegacyItemMigrationService.Mode effectiveMode = parseMode(mode);
        return MigrationPreviewView.of(migration.preview(effectiveMode), effectiveMode.name());
    }

    /**
     * 执行存量条目迁移 —— 把「已审核通过」的草稿条目置为生效。
     *
     * <p><b>这是写操作</b>，但只改条目状态、不改知识内容 ——
     * 内容在审核批准那一刻就已经写好了，迁移只是把状态补齐。
     *
     * <p><b>必须在打开治理过滤开关之前执行</b>：存量条目全是草稿态，
     * 过滤一开业务轨检索会全部落空。
     *
     * @param mode 迁移模式，默认只迁「已审核通过」的条目
     * @return 迁移报告
     */
    @PostMapping("/migration/legacy-items")
    public MigrationResultView migrateLegacyItems(
            @RequestParam(required = false) String mode) {
        LegacyItemMigrationService.Mode effectiveMode = parseMode(mode);
        LegacyItemMigrationService.MigrationReport report =
                migration.migrate(Instant.now(), effectiveMode);
        return MigrationResultView.of(report, effectiveMode.name());
    }

    /**
     * 解析迁移模式取值。
     *
     * <p>取值非法时回退到保守模式并记日志 —— 迁移是批量改状态的操作，
     * 不能因为参数写错就按激进模式执行。
     *
     * @param raw 原始取值
     * @return 迁移模式
     */
    private LegacyItemMigrationService.Mode parseMode(String raw) {
        if (raw == null || raw.isBlank()) {
            return LegacyItemMigrationService.Mode.REVIEWED_ONLY;
        }
        try {
            return LegacyItemMigrationService.Mode.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            log.warn("迁移模式 {} 不可识别，回退到保守模式 REVIEWED_ONLY", raw);
            return LegacyItemMigrationService.Mode.REVIEWED_ONLY;
        }
    }

    /**
     * 解析查询时刻 —— 格式非法时回退到当前时刻。
     *
     * <p>回退而不是报错：运维用浏览器手敲这个参数很常见，
     * 参数写错不该让整个巡检页面白屏。
     *
     * @param raw 原始取值
     * @return 时刻
     */
    private Instant parseMoment(String raw) {
        if (raw == null || raw.isBlank()) {
            return Instant.now();
        }
        try {
            return Instant.parse(raw.trim());
        } catch (RuntimeException e) {
            return Instant.now();
        }
    }
}
