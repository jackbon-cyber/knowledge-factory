package com.company.bj.agent.memorykb.factory;

import com.company.bj.agent.memorykb.agent.CuratorAgentFactory;
import com.company.bj.agent.memorykb.config.AgentProperties;
import com.company.bj.agent.memorykb.factory.curator.CuratorRunRepository;
import com.company.bj.agent.memorykb.factory.approval.ApprovalService;
import com.company.bj.agent.memorykb.factory.approval.CurationApprovalRepository;
import com.company.bj.agent.memorykb.factory.approval.CurationProposalRepository;
import com.company.bj.agent.memorykb.factory.approval.JdbcCurationApprovalRepository;
import com.company.bj.agent.memorykb.factory.agent.AgentRegistry;
import com.company.bj.agent.memorykb.factory.approval.JdbcCurationProposalRepository;
import com.company.bj.agent.memorykb.factory.consistency.ConsistencyAuditor;
import com.company.bj.agent.memorykb.factory.curator.CuratorService;
import com.company.bj.agent.memorykb.factory.curator.CurationSynthesisService;
import com.company.bj.agent.memorykb.factory.curator.KnowledgeWriter;
import com.company.bj.agent.memorykb.factory.flag.FlagAgingService;
import com.company.bj.agent.memorykb.factory.observability.MultiDomainGovernanceView;
import com.company.bj.agent.memorykb.factory.provenance.ProvenanceQueryService;
import com.company.bj.agent.memorykb.factory.schedule.CurationProperties;
import com.company.bj.agent.memorykb.factory.schedule.CuratorLockRepository;
import com.company.bj.agent.memorykb.factory.schedule.CuratorSchedulingTrigger;
import com.company.bj.agent.memorykb.factory.schedule.CuratorScheduler;
import com.company.bj.agent.memorykb.factory.schedule.JdbcCuratorLockRepository;
import java.time.Duration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.BeanPostProcessor;
import com.company.bj.agent.memorykb.factory.curator.IngestionContentWriter;
import com.company.bj.agent.memorykb.factory.curator.JdbcCuratorRunRepository;
import com.company.bj.agent.memorykb.factory.curator.KnowledgeContentWriter;
import com.company.bj.agent.memorykb.factory.flag.JdbcKnowledgeFlagRepository;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlagRepository;
import com.company.bj.agent.memorykb.factory.item.GovernedKnowledgeVisibility;
import com.company.bj.agent.memorykb.factory.item.JdbcKnowledgeItemRepository;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItemRepository;
import com.company.bj.agent.memorykb.factory.item.LegacyItemMigrationService;
import com.company.bj.agent.memorykb.factory.provenance.ProvenanceService;
import com.company.bj.agent.memorykb.factory.version.VersionGovernanceProperties;
import com.company.bj.agent.memorykb.factory.trace.AgentTraceRepository;
import com.company.bj.agent.memorykb.factory.trace.JdbcAgentTraceRepository;
import com.company.bj.agent.memorykb.knowledge.IngestionService;
import com.company.bj.agent.memorykb.knowledge.KnowledgeVisibility;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.model.Model;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 知识工厂组件的 Spring 装配。
 *
 * <p><b>职责边界</b>：本类只装配治理层（标记、轨迹、条目、运行记录、策展）。
 * 存储、检索、切片、嵌入沿用 {@code KnowledgeConfiguration}，零改动。
 *
 * <p><b>写权限的落点</b>：策展服务（{@link CuratorService}）是唯一持有
 * 知识写入路径的组件，它只被 {@link CuratorAgentFactory} 装配 ——
 * 业务轨拿不到这个 Bean，写入纪律由此保证。
 */
@Configuration
public class KnowledgeFactoryConfiguration {

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(KnowledgeFactoryConfiguration.class);

    /**
     * 提供缺口标记仓储。
     *
     * @param dataSource 数据源
     * @return 标记仓储
     */
    @Bean
    public KnowledgeFlagRepository knowledgeFlagRepository(DataSource dataSource) {
        return new JdbcKnowledgeFlagRepository(dataSource);
    }

    /**
     * 提供运行轨迹仓储。
     *
     * @param dataSource 数据源
     * @param mapper     JSON 序列化器
     * @return 轨迹仓储
     */
    @Bean
    public AgentTraceRepository agentTraceRepository(DataSource dataSource, ObjectMapper mapper) {
        return new JdbcAgentTraceRepository(dataSource, mapper);
    }

    /**
     * 提供知识条目仓储。
     *
     * @param dataSource 数据源
     * @param mapper     JSON 序列化器
     * @return 条目仓储
     */
    @Bean
    public KnowledgeItemRepository knowledgeItemRepository(DataSource dataSource, ObjectMapper mapper) {
        return new JdbcKnowledgeItemRepository(dataSource, mapper);
    }

    /**
     * 提供策展运行记录仓储。
     *
     * @param dataSource 数据源
     * @param mapper     JSON 序列化器
     * @return 运行记录仓储
     */
    @Bean
    public CuratorRunRepository curatorRunRepository(DataSource dataSource, ObjectMapper mapper) {
        return new JdbcCuratorRunRepository(dataSource, mapper);
    }

    /**
     * 提供信源权威判定服务。
     *
     * @return 信源服务
     */
    @Bean
    public ProvenanceService provenanceService() {
        return new ProvenanceService();
    }

    /**
     * 提供知识正文写入端口。
     *
     * <p>复用既有摄取管线，向量库写入零改动。
     *
     * @param ingestion 摄取服务
     * @return 内容写入端口
     */
    @Bean
    public KnowledgeContentWriter knowledgeContentWriter(IngestionService ingestion) {
        return new IngestionContentWriter(ingestion);
    }

    /**
     * 提供策展服务。
     *
     * <p><b>唯一持有知识写入路径的组件</b>。
     *
     * @param flags      标记仓储
     * @param traces     轨迹仓储
     * @param items      条目仓储
     * @param runs       运行记录仓储
     * @param provenance 信源服务
     * @param contentWriter 知识正文写入端口
     * @return 策展服务
     */
    @Bean
    public CuratorService curatorService(KnowledgeFlagRepository flags, AgentTraceRepository traces,
                                         KnowledgeItemRepository items, CuratorRunRepository runs,
                                         ProvenanceService provenance,
                                         KnowledgeContentWriter contentWriter) {
        return new CuratorService(flags, traces, items, runs, provenance, contentWriter);
    }

    /**
     * 提供策展智能体工厂。
     *
     * @param props   智能体配置
     * @param model   对话模型
     * @param curator 策展服务
     * @return 策展智能体工厂
     */
    @Bean
    public CuratorAgentFactory curatorAgentFactory(AgentProperties props, Model agentChatModel,
                                                    CuratorService curator) {
        return new CuratorAgentFactory(props, agentChatModel, curator);
    }

    // ===== 阶段二：审核闸门与调度 =====

    /**
     * 提供策展配置。
     *
     * <p><b>默认值刻意保守</b>：调度默认关闭、闸门默认开启。
     * 上线时不要突然开始自动写知识库。
     *
     * @return 策展配置
     */
    @Bean
    public CurationProperties curationProperties(
            @Value("${memorykb.curation.scheduler.enabled:false}") boolean schedulerEnabled,
            @Value("${memorykb.curation.scheduler.interval-seconds:3600}") long intervalSeconds,
            @Value("${memorykb.curation.batch-size:10}") int batchSize,
            @Value("${memorykb.curation.lock-lease-seconds:600}") long lockLeaseSeconds,
            @Value("${memorykb.curation.approval-gate.enabled:true}") boolean gateEnabled,
            @Value("${memorykb.version-governance.cross-item-synthesis:false}")
            boolean crossItemSynthesisEnabled) {
        return new CurationProperties(schedulerEnabled, Duration.ofSeconds(intervalSeconds),
                batchSize, Duration.ofSeconds(lockLeaseSeconds), gateEnabled,
                crossItemSynthesisEnabled);
    }

    /**
     * 提供修复方案仓储。
     *
     * @param dataSource 数据源
     * @return 方案仓储
     */
    @Bean
    public CurationProposalRepository curationProposalRepository(DataSource dataSource,
            ObjectMapper mapper) {
        return new JdbcCurationProposalRepository(dataSource, mapper);
    }

    /**
     * 提供审核记录仓储。
     *
     * @param dataSource 数据源
     * @return 审核记录仓储
     */
    @Bean
    public CurationApprovalRepository curationApprovalRepository(DataSource dataSource) {
        return new JdbcCurationApprovalRepository(dataSource);
    }

    /**
     * 提供策展互斥锁仓储。
     *
     * @param dataSource 数据源
     * @return 互斥锁仓储
     */
    @Bean
    public CuratorLockRepository curatorLockRepository(DataSource dataSource) {
        return new JdbcCuratorLockRepository(dataSource);
    }

    /**
     * 提供知识写入器。
     *
     * <p>它是<b>知识库唯一写入点</b>的实现 —— 业务智能体物理上拿不到这个组件，
     * 写入纪律不受影响。
     *
     * @param items        条目仓储
     * @param flags        标记仓储
     * @param provenance   信源服务
     * @param contentWriter 知识正文写入端口
     * @return 知识写入器
     */
    @Bean
    public KnowledgeWriter knowledgeWriter(KnowledgeItemRepository items,
            KnowledgeFlagRepository flags, ProvenanceService provenance,
            KnowledgeContentWriter contentWriter) {
        return new KnowledgeWriter(items, flags, provenance, contentWriter);
    }

    /**
     * 提供审核服务。
     *
     * @param proposals  方案仓储
     * @param approvals  审核记录仓储
     * @param flags      标记仓储
     * @param writer     知识写入器
     * @param properties 策展配置
     * @return 审核服务
     */
    @Bean
    public ApprovalService approvalService(CurationProposalRepository proposals,
            CurationApprovalRepository approvals, KnowledgeFlagRepository flags,
            KnowledgeWriter writer, CurationProperties properties) {
        return new ApprovalService(proposals, approvals, flags, writer,
                properties.approvalGateEnabled());
    }

    /**
     * 提供策展调度器。
     *
     * @param curator    策展服务
     * @param approvals  审核服务
     * @param locks      互斥锁仓储
     * @param properties 策展配置
     * @return 调度器
     */
    @Bean
    public CuratorScheduler curatorScheduler(CuratorService curator, ApprovalService approvals,
            CuratorLockRepository locks, CurationProperties properties) {
        return new CuratorScheduler(curator, approvals, locks, properties);
    }

    /**
     * 把审核服务装到策展服务上，打破两者的循环依赖。
     *
     * <p>用 {@link BeanPostProcessor} 而不是「再声明一个 CuratorService Bean」——
     * 后者会让容器里出现两个同类型 Bean，注入点直接歧义。
     *
     * <p>回调只在策展服务 Bean 初始化后调用，此时审核服务已就绪，
     * 依赖是单向的：策展服务 ← 审核服务 ← 写入器。
     *
     * @param approvals  审核服务
     * @param properties 策展配置
     * @return 后置处理器
     */
    @Bean
    public BeanPostProcessor curatorApprovalWiring(ApprovalService approvals,
            CurationProperties properties) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof CuratorService curator) {
                    curator.attachApprovalService(approvals, properties.approvalGateEnabled());
                }
                return bean;
            }
        };
    }

    /**
     * 提供策展定时任务。
     *
     * <p><b>只在调度启用时才注册</b>：不启用时连触发器都不存在，
     * 避免「配错了开关但定时任务还在跑」这种半启用状态。
     *
     * <p><b>线程池显式创建</b>，不用 {@code Executors} 工厂方法 ——
     * 单线程、有界队列、固定命名，便于停机时干净回收。
     *
     * @param scheduler  调度器
     * @param properties 策展配置
     * @return 定时任务句柄
     */
    @Bean(destroyMethod = "shutdown")
    public CuratorSchedulingTrigger curatorSchedulingTrigger(CuratorScheduler scheduler,
            CurationProperties properties) {
        CuratorSchedulingTrigger trigger = new CuratorSchedulingTrigger();
        if (!properties.schedulerEnabled()) {
            log.info("策展定时调度未启用，手动策展仍可用");
            return trigger;
        }
        trigger.start(scheduler, properties.scheduleInterval());
        log.info("策展定时调度已启用，周期 {} 秒", properties.scheduleInterval().toSeconds());
        return trigger;
    }

    // ===== 阶段三：版本治理、一致性巡检、跨条目归纳 =====

    /**
     * 提供阶段三的版本治理配置。
     *
     * <p><b>默认值全部关闭</b> —— 单信源退化路径、跨条目归纳、老化清理
     * 三个开关都是「打开后行为会变」的那种，不该在部署时默认生效。
     *
     * @param allowSingleSourceFallback 是否允许单信源退化路径
     * @param flagAgingDays              老化标记清理阈值（天）
     * @param crossItemSynthesis         是否启用跨条目归纳
     * @return 版本治理配置
     */
    @Bean
    public VersionGovernanceProperties versionGovernanceProperties(
            @Value("${memorykb.version-governance.allow-single-source-fallback:false}")
            boolean allowSingleSourceFallback,
            @Value("${memorykb.version-governance.flag-aging-days:0}") int flagAgingDays,
            @Value("${memorykb.version-governance.cross-item-synthesis:false}")
            boolean crossItemSynthesis) {
        return new VersionGovernanceProperties(allowSingleSourceFallback, flagAgingDays,
                crossItemSynthesis);
    }

    /**
     * 提供治理可见性 —— 依据关系库的治理元数据决定业务轨能看到哪些知识。
     *
     * <p><b>开关默认关闭</b>：存量数据全部停在草稿态
     * （阶段三此前的实现从不把条目推到生效），
     * 过滤一开，业务轨检索会全部落空 —— 那不是「更安全」，是「不可用」。
     * 上线顺序必须是：先跑数据迁移把已确认的存量条目置为生效，
     * 再打开本开关。
     *
     * @param items   条目仓储
     * @param enabled 是否启用治理过滤
     * @return 治理可见性
     */
    @Bean
    public KnowledgeVisibility governedKnowledgeVisibility(KnowledgeItemRepository items,
            @Value("${memorykb.version-governance.governed-retrieval-enabled:false}") boolean enabled) {
        if (!enabled) {
            log.info("业务轨治理过滤未启用，检索结果不做生效状态过滤");
        }
        return new GovernedKnowledgeVisibility(items, enabled);
    }

    /**
     * 提供存量条目迁移服务。
     *
     * <p>打开治理过滤开关<b>之前</b>必须先跑一次迁移 ——
     * 存量条目全是草稿态，过滤一开业务轨检索会全部落空（见 ADR D11）。
     *
     * @param items     条目仓储
     * @param flags     标记仓储
     * @param proposals 方案仓储
     * @return 迁移服务
     */
    @Bean
    public LegacyItemMigrationService legacyItemMigrationService(
            KnowledgeItemRepository items, KnowledgeFlagRepository flags,
            CurationProposalRepository proposals) {
        return new LegacyItemMigrationService(items, flags, proposals);
    }

    /**
     * 提供跨条目归纳服务。
     *
     * <p>它是<b>策展轨相对业务轨的核心增量</b> —— 把多条同主题标记
     * 汇聚成一条知识。冲突时只记录不裁决，裁决交由阶段二的审核闸门。
     *
     * @param provenance 信源服务
     * @return 归纳服务
     */
    @Bean
    public CurationSynthesisService curationSynthesisService(ProvenanceService provenance) {
        return new CurationSynthesisService(provenance);
    }

    /**
     * 提供溯源查询服务。
     *
     * @param items 条目仓储
     * @return 溯源查询服务
     */
    @Bean
    public ProvenanceQueryService provenanceQueryService(KnowledgeItemRepository items) {
        return new ProvenanceQueryService(items);
    }

    /**
     * 提供老化标记清理服务。
     *
     * @param flags      标记仓储
     * @param properties 版本治理配置
     * @return 老化清理服务
     */
    @Bean
    public FlagAgingService flagAgingService(KnowledgeFlagRepository flags,
            VersionGovernanceProperties properties) {
        return new FlagAgingService(flags, properties.flagAgingWindow());
    }

    /**
     * 提供一致性巡检服务。
     *
     * <p>向量库客户端为 {@code null} 时巡检会显式报告「无法检查」，
     * 而不会误报「无脱节」。
     *
     * @param items    条目仓储
     * @param chroma   向量库客户端，可为 {@code null}
     * @param chromaProperties 向量库配置
     * @return 巡检服务
     */
    @Bean
    public ConsistencyAuditor consistencyAuditor(KnowledgeItemRepository items,
            ObjectProvider<com.company.bj.agent.memorykb.chroma.ChromaClient> chroma,
            com.company.bj.agent.memorykb.config.ChromaProperties chromaProperties) {
        return new ConsistencyAuditor(items, chroma.getIfAvailable(),
                chromaProperties.getKnowledgeCollection());
    }

    /**
     * 把阶段三的开关装到策展服务上。
     *
     * <p>与审核闸门的装配方式一致 —— 用 {@link BeanPostProcessor} 而非
     * 重建 Bean，避免容器里出现两个同类型 Bean。
     *
     * @param properties 版本治理配置
     * @return 后置处理器
     */
    @Bean
    public BeanPostProcessor curatorVersionGovernanceWiring(
            VersionGovernanceProperties properties,
            CurationSynthesisService synthesisService) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof CuratorService curator) {
                    curator.attachVersionGovernance(properties.allowSingleSourceFallback());
                    curator.attachSynthesisService(synthesisService,
                            properties.crossItemSynthesis());
                }
                return bean;
            }
        };
    }

    /**
     * 提供业务智能体注册表。
     *
     * <p><b>注册表是可查询的</b> —— 它回答「现在接了哪些智能体、分别属于哪个域」。
     * 配置里的一个 {@code domain} 字段能标注单个智能体，
     * 但回答不了「接了哪些」。
     *
     * @return 注册表
     */
    @Bean
    public AgentRegistry agentRegistry() {
        return new AgentRegistry();
    }

    /**
     * 提供多域治理观测服务。
     *
     * @param flags         标记仓储
     * @param agentRegistry 智能体注册表
     * @param properties    版本治理配置，提供老化阈值
     * @return 观测服务
     */
    @Bean
    public MultiDomainGovernanceView multiDomainGovernanceView(
            KnowledgeFlagRepository flags, AgentRegistry agentRegistry,
            VersionGovernanceProperties properties, CuratorRunRepository runs) {
        return new MultiDomainGovernanceView(flags, agentRegistry, properties.flagAgingWindow(),
                runs);
    }
}
