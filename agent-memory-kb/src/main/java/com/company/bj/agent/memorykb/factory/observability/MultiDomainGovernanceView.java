package com.company.bj.agent.memorykb.factory.observability;

import com.company.bj.agent.memorykb.factory.agent.AgentRegistry;
import com.company.bj.agent.memorykb.factory.curator.CuratorRun;
import com.company.bj.agent.memorykb.factory.curator.CuratorRunRepository;
import com.company.bj.agent.memorykb.factory.domain.KnowledgeDomain;
import com.company.bj.agent.memorykb.factory.flag.FlagStatus;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlag;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlagRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 多业务域的治理观测服务。
 *
 * <p><b>为什么单库视角答不上规模化的问题</b>：多域接入后，
 * 「哪个域的缺口在堆积」「哪个域的标记老化最快」「哪个域的策展失败了」
 * 这些问题，用「全库一个数字」的视角是答不出来的 ——
 * 一个域正常、另一个域积压三千条，全库统计会显示「总数三千」，
 * 看不出问题出在哪。
 *
 * <p><b>无积压的域也要出现</b>：只列出有积压的域，
 * 就无法回答「有没有域被漏掉了」—— 而那正是需要防的情况。
 */
public class MultiDomainGovernanceView {

    /** 缺口标记仓储。 */
    private final KnowledgeFlagRepository flags;

    /** 智能体注册表 —— 提供已登记的业务域清单。 */
    private final AgentRegistry agentRegistry;

    /** 策展运行记录仓储 —— 提供各域最近一次策展的状态。 */
    private final CuratorRunRepository runs;

    /** 老化阈值时长 —— 超过此时长的待处理标记算「已超时」。 */
    private final Duration agingWindow;

    /**
     * 构造观测服务。
     *
     * @param flags         标记仓储
     * @param agentRegistry 智能体注册表
     * @param agingWindow   老化阈值时长
     */
    public MultiDomainGovernanceView(KnowledgeFlagRepository flags, AgentRegistry agentRegistry,
                                     Duration agingWindow) {
        this(flags, agentRegistry, agingWindow, null);
    }

    /**
     * 构造观测服务。
     *
     * @param flags         标记仓储
     * @param agentRegistry 智能体注册表
     * @param agingWindow   老化阈值时长
     * @param runs          策展运行记录仓储，可为 {@code null}
     */
    public MultiDomainGovernanceView(KnowledgeFlagRepository flags, AgentRegistry agentRegistry,
                                     Duration agingWindow, CuratorRunRepository runs) {
        this.flags = flags;
        this.agentRegistry = agentRegistry;
        this.agingWindow = agingWindow == null ? Duration.ZERO : agingWindow;
        this.runs = runs;
    }

    /**
     * 构造按业务域分组的缺口积压视图。
     *
     * <p><b>域清单的来源</b>：已登记的业务域 + 标记里实际出现过的域。
     * 只用前者会漏掉「有标记但没登记」的域；只用后者会漏掉
     * 「已接入但还没有缺口」的域 —— 两者取并集才完整。
     *
     * @param now 当前时刻，用于判断哪些标记已超时
     * @return 各域的积压视图
     */
    public List<DomainBacklog> backlogByDomain(Instant now) {
        List<KnowledgeFlag> pending = flags.findByStatus(FlagStatus.PENDING);
        Instant threshold = now.minus(agingWindow);

        Map<String, Integer> pendingCounts = new LinkedHashMap<>();
        Map<String, Integer> staleCounts = new LinkedHashMap<>();
        Set<String> domains = collectDomains(pending);

        for (KnowledgeFlag flag : pending) {
            String domain = KnowledgeDomain.normalize(flag.domainId());
            pendingCounts.merge(domain, 1, Integer::sum);
            if (!agingWindow.isZero() && !agingWindow.isNegative()
                    && flag.createdAt().isBefore(threshold)) {
                staleCounts.merge(domain, 1, Integer::sum);
            }
        }

        List<DomainBacklog> view = new ArrayList<>(domains.size());
        for (String domain : domains) {
            view.add(new DomainBacklog(domain,
                    pendingCounts.getOrDefault(domain, 0),
                    staleCounts.getOrDefault(domain, 0)));
        }
        return view;
    }

    /**
     * 收集业务域清单 —— 注册表与实际标记的并集。
     *
     * @param pending 待处理标记
     * @return 域标识清单，保持稳定顺序
     */
    private Set<String> collectDomains(List<KnowledgeFlag> pending) {
        Set<String> domains = new LinkedHashSet<>();
        if (agentRegistry != null) {
            domains.addAll(agentRegistry.listDomains());
        }
        for (KnowledgeFlag flag : pending) {
            domains.add(KnowledgeDomain.normalize(flag.domainId()));
        }
        if (domains.isEmpty()) {
            // 一个域都没接入时至少报缺省域 —— 空列表会让「有没有域」无从判断
            domains.add(KnowledgeDomain.DEFAULT_DOMAIN_ID);
        }
        return domains;
    }

    /**
     * 按业务域查询最近一次策展的运行状态。
     *
     * <p><b>「从未策展过」必须可区分</b>：返回空对象或空指针，
     * 调用方会误以为「查了但没有」—— 而事实是「压根没跑过」。
     * 前者意味着策展跑了但没产出，后者意味着策展没被调度，
     * 要采取的行动完全不同。
     *
     * @param domainId 业务域标识
     * @return 该域最近一次策展的运行状态；从未策展过时返回带「尚无运行记录」的状态
     */
    public DomainRunStatus runStatusByDomain(String domainId) {
        String normalized = KnowledgeDomain.normalize(domainId);
        if (runs == null) {
            return DomainRunStatus.neverRun(normalized);
        }
        CuratorRun latest = null;
        for (CuratorRun run : runs.findAll()) {
            if (!run.domainIds().contains(normalized)) {
                continue;
            }
            if (latest == null || run.startedAt().isAfter(latest.startedAt())) {
                latest = run;
            }
        }
        if (latest == null) {
            return DomainRunStatus.neverRun(normalized);
        }
        return new DomainRunStatus(normalized, true, latest.id(),
                latest.startedAt(), latest.finishedAt(),
                latest.status() == null ? null : latest.status().name(),
                latest.finishedAt() == null ? "运行尚未结束" : null);
    }

    /**
     * 某个业务域的策展运行状态。
     *
     * @param domainId     业务域标识
     * @param hasRun       是否有过运行记录
     * @param runId        最近一次运行标识，未运行过时为空
     * @param startedAt    最近一次开始时间，未运行过时为空
     * @param finishedAt   最近一次结束时间，未结束时为空
     * @param status       最近一次运行状态，未运行时为空
     * @param failureReason 失败或异常原因；无异常时为空
     */
    public record DomainRunStatus(String domainId, boolean hasRun, String runId,
                                   Instant startedAt, Instant finishedAt,
                                   String status, String failureReason) {

        /**
         * 构造「从未策展过」的状态。
         *
         * @param domainId 业务域标识
         * @return 运行状态
         */
        public static DomainRunStatus neverRun(String domainId) {
            return new DomainRunStatus(domainId, false, null, null, null, null,
                    "尚无运行记录");
        }
    }

    /**
     * 某个业务域的缺口积压。
     *
     * @param domainId    业务域标识
     * @param pendingCount 待处理标记数
     * @param staleCount  其中已超时（老化）的标记数
     */
    public record DomainBacklog(String domainId, int pendingCount, int staleCount) {
    }
}
