package com.company.bj.agent.memorykb.web;

import com.company.bj.agent.memorykb.factory.consistency.ConsistencyAuditor;
import com.company.bj.agent.memorykb.factory.flag.FlagAgingService;
import com.company.bj.agent.memorykb.factory.item.ItemStatus;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItem;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItemRepository;
import com.company.bj.agent.memorykb.factory.provenance.ProvenanceQueryService;
import com.company.bj.agent.memorykb.web.dto.AgingResultView;
import com.company.bj.agent.memorykb.web.dto.ConsistencyReportView;
import com.company.bj.agent.memorykb.web.dto.KnowledgeItemView;
import com.company.bj.agent.memorykb.web.dto.ProvenanceView;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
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

    /** 条目仓储。 */
    private final KnowledgeItemRepository items;

    /** 溯源反查服务。 */
    private final ProvenanceQueryService provenance;

    /** 一致性巡检服务。 */
    private final ConsistencyAuditor auditor;

    /** 老化清理服务。 */
    private final FlagAgingService aging;

    /**
     * 构造治理运维接口。
     *
     * @param items      条目仓储
     * @param provenance 溯源反查服务
     * @param auditor    一致性巡检服务
     * @param aging      老化清理服务
     */
    public KnowledgeGovernanceController(KnowledgeItemRepository items,
            ProvenanceQueryService provenance, ConsistencyAuditor auditor,
            FlagAgingService aging) {
        this.items = items;
        this.provenance = provenance;
        this.auditor = auditor;
        this.aging = aging;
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
