package com.company.bj.agent.memorykb.factory.observability;

import static org.assertj.core.api.Assertions.assertThat;

import com.company.bj.agent.memorykb.factory.agent.AgentRegistration;
import com.company.bj.agent.memorykb.factory.agent.AgentRegistry;
import com.company.bj.agent.memorykb.factory.curator.CuratorRun;
import com.company.bj.agent.memorykb.factory.curator.CuratorRunRepository;
import com.company.bj.agent.memorykb.factory.domain.KnowledgeDomain;
import com.company.bj.agent.memorykb.factory.flag.FlagStatus;
import com.company.bj.agent.memorykb.factory.flag.IssueType;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlag;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlagRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 多业务域治理观测测试。
 *
 * <p>钉住三件事：
 * <ol>
 *   <li>各域的缺口计数必须正确，且无积压的域也要出现 ——
 *       只列出有积压的域，「有没有域被漏掉了」就无从判断；</li>
 *   <li>策展运行状态按域可查，「从未策展过」必须可区分 ——
 *       「跑了但没产出」与「压根没调度」要采取的行动完全不同；</li>
 *   <li>缺省域是缺省域，不是公共域 —— 它不该吸收其他域的数据。</li>
 * </ol>
 */
class GovernanceMultiDomainObservabilityTest {

    /** 老化阈值 —— 一小时。 */
    private static final Duration AGING_WINDOW = Duration.ofHours(1);

    /** 当前时刻 —— 测试内固定，避免时间漂移。 */
    private static final Instant NOW = Instant.parse("2026-12-08T12:00:00Z");

    /** 标记仓储替身。 */
    private final FakeFlagRepository flags = new FakeFlagRepository();

    /** 注册表。 */
    private final AgentRegistry registry = new AgentRegistry();

    /** 运行记录仓储替身。 */
    private final FakeRunRepository runs = new FakeRunRepository();

    /**
     * 各域的缺口计数正确，无积压的域也出现。
     */
    @Test
    @DisplayName("各域缺口计数正确且无积压的域也出现")
    void backlogCountsAreCorrectPerDomain() {
        registry.register(new AgentRegistration("reporter-a", "sales", "销售助手"));
        registry.register(new AgentRegistration("reporter-b", "finance", "财务助手"));
        registry.register(new AgentRegistration("reporter-c",
                KnowledgeDomain.DEFAULT_DOMAIN_ID, "未分域助手"));

        // f1 早于老化阈值，f2 未超时 —— 用来验证「超时数」不是「待处理数」
        flags.add(pendingFlag("f1", "sales", NOW.minusSeconds(7200)));
        flags.add(pendingFlag("f2", "sales", NOW.minusSeconds(300)));
        flags.add(pendingFlag("f3", "finance", NOW.minusSeconds(60)));

        MultiDomainGovernanceView view = new MultiDomainGovernanceView(
                flags, registry, AGING_WINDOW, runs);

        List<MultiDomainGovernanceView.DomainBacklog> backlogs = view.backlogByDomain(NOW);

        // sales 有 2 条待处理，其中 1 条超过老化阈值
        MultiDomainGovernanceView.DomainBacklog sales = backlogs.stream()
                .filter(item -> "sales".equals(item.domainId()))
                .findFirst()
                .orElseThrow();
        assertThat(sales.pendingCount()).isEqualTo(2);
        assertThat(sales.staleCount()).isEqualTo(1);

        // finance 有 1 条待处理，未超时
        MultiDomainGovernanceView.DomainBacklog finance = backlogs.stream()
                .filter(item -> "finance".equals(item.domainId()))
                .findFirst()
                .orElseThrow();
        assertThat(finance.pendingCount()).isEqualTo(1);
        assertThat(finance.staleCount()).isZero();

        // default 域已登记但无积压 —— 仍须出现
        assertThat(backlogs.stream().map(MultiDomainGovernanceView.DomainBacklog::domainId))
                .contains("default");
        MultiDomainGovernanceView.DomainBacklog defaultDomain = backlogs.stream()
                .filter(item -> KnowledgeDomain.DEFAULT_DOMAIN_ID.equals(item.domainId()))
                .findFirst()
                .orElseThrow();
        assertThat(defaultDomain.pendingCount()).isZero();
    }

    /**
     * 一个域都没接入时至少报缺省域 —— 空列表会让「有没有域」无从判断。
     */
    @Test
    @DisplayName("没有任何域时至少报缺省域")
    void defaultDomainIsReportedWhenNoDomainExists() {
        MultiDomainGovernanceView view = new MultiDomainGovernanceView(
                flags, registry, AGING_WINDOW, runs);

        List<MultiDomainGovernanceView.DomainBacklog> backlogs = view.backlogByDomain(NOW);

        assertThat(backlogs).hasSize(1);
        assertThat(backlogs.get(0).domainId()).isEqualTo(KnowledgeDomain.DEFAULT_DOMAIN_ID);
        assertThat(backlogs.get(0).pendingCount()).isZero();
    }

    /**
     * 从未策展过的域返回可区分的状态。
     */
    @Test
    @DisplayName("从未策展过的域有可区分的返回")
    void neverCuratedDomainIsDistinguishable() {
        MultiDomainGovernanceView view = new MultiDomainGovernanceView(
                flags, registry, AGING_WINDOW, runs);

        MultiDomainGovernanceView.DomainRunStatus status = view.runStatusByDomain("sales");

        assertThat(status.hasRun()).isFalse();
        assertThat(status.runId()).isNull();
        assertThat(status.status()).isNull();
        assertThat(status.failureReason()).isEqualTo("尚无运行记录");
    }

    /**
     * 有运行记录时返回最近一次的状态。
     */
    @Test
    @DisplayName("返回该域最近一次策展的结果")
    void latestRunStatusIsReported() {
        runs.add(CuratorRun.started("run-1", NOW.minusSeconds(600), true, List.of("sales"))
                .finished(NOW.minusSeconds(590), List.of("f1"), List.of("i1"),
                        CuratorRun.RunStatus.SUCCESS));
        runs.add(CuratorRun.started("run-2", NOW.minusSeconds(300), true, List.of("sales"))
                .finished(NOW.minusSeconds(290), List.of("f2"), List.of("i2"),
                        CuratorRun.RunStatus.FAILED));
        runs.add(CuratorRun.started("run-3", NOW.minusSeconds(100), true, List.of("finance"))
                .finished(NOW.minusSeconds(90), List.of("f3"), List.of("i3"),
                        CuratorRun.RunStatus.SUCCESS));

        MultiDomainGovernanceView view = new MultiDomainGovernanceView(
                flags, registry, AGING_WINDOW, runs);

        MultiDomainGovernanceView.DomainRunStatus sales = view.runStatusByDomain("sales");

        // 最近一次是失败的那次 —— 不是「第一次成功」，也不是「任意一次」
        assertThat(sales.hasRun()).isTrue();
        assertThat(sales.runId()).isEqualTo("run-2");
        assertThat(sales.status()).isEqualTo("FAILED");
        assertThat(sales.finishedAt()).isEqualTo(NOW.minusSeconds(290));

        // finance 的运行不受 sales 的影响
        assertThat(view.runStatusByDomain("finance").runId()).isEqualTo("run-3");
    }

    /**
     * 缺省域不会吸收其他域的运行记录。
     */
    @Test
    @DisplayName("缺省域不是公共域")
    void defaultDomainDoesNotAbsorbOtherDomains() {
        runs.add(CuratorRun.started("run-1", NOW.minusSeconds(600), true, List.of("sales"))
                .finished(NOW.minusSeconds(590), List.of(), List.of(),
                        CuratorRun.RunStatus.SUCCESS));

        MultiDomainGovernanceView view = new MultiDomainGovernanceView(
                flags, registry, AGING_WINDOW, runs);

        assertThat(view.runStatusByDomain(KnowledgeDomain.DEFAULT_DOMAIN_ID).hasRun()).isFalse();
    }

    /**
     * 构造一条待处理标记。
     *
     * @param id        标记标识
     * @param domainId  业务域标识
     * @param createdAt 上报时间
     * @return 标记
     */
    private KnowledgeFlag pendingFlag(String id, String domainId, Instant createdAt) {
        return KnowledgeFlag.pending(id, "reporter", domainId, null,
                IssueType.MISSING, "缺少说明", null, createdAt);
    }

    /**
     * 内存标记仓储替身。
     */
    private static final class FakeFlagRepository implements KnowledgeFlagRepository {

        /** 标记清单。 */
        private final List<KnowledgeFlag> stored = new ArrayList<>();

        @Override
        public void save(KnowledgeFlag flag) {
            stored.removeIf(item -> item.id().equals(flag.id()));
            stored.add(flag);
        }

        @Override
        public java.util.Optional<KnowledgeFlag> findById(String id) {
            return stored.stream().filter(item -> item.id().equals(id)).findFirst();
        }

        @Override
        public List<KnowledgeFlag> findByStatus(FlagStatus status) {
            return stored.stream().filter(item -> item.status() == status).toList();
        }

        @Override
        public boolean updateStatus(String id, FlagStatus newStatus) {
            return false;
        }

        /**
         * 追加一条标记。
         *
         * @param flag 标记
         */
        void add(KnowledgeFlag flag) {
            stored.add(flag);
        }
    }

    /**
     * 内存运行记录仓储替身。
     */
    private static final class FakeRunRepository implements CuratorRunRepository {

        /** 运行记录清单。 */
        private final List<CuratorRun> stored = new ArrayList<>();

        @Override
        public void save(CuratorRun run) {
            stored.removeIf(item -> item.id().equals(run.id()));
            stored.add(run);
        }

        @Override
        public java.util.Optional<CuratorRun> findById(String id) {
            return stored.stream().filter(item -> item.id().equals(id)).findFirst();
        }

        @Override
        public List<CuratorRun> findAll() {
            return List.copyOf(stored);
        }

        /**
         * 追加一条运行记录。
         *
         * @param run 运行记录
         */
        void add(CuratorRun run) {
            stored.add(run);
        }
    }
}
