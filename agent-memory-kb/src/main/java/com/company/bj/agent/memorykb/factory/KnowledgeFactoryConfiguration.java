package com.company.bj.agent.memorykb.factory;

import com.company.bj.agent.memorykb.agent.CuratorAgentFactory;
import com.company.bj.agent.memorykb.config.AgentProperties;
import com.company.bj.agent.memorykb.factory.curator.CuratorRunRepository;
import com.company.bj.agent.memorykb.factory.curator.CuratorService;
import com.company.bj.agent.memorykb.factory.curator.IngestionContentWriter;
import com.company.bj.agent.memorykb.factory.curator.JdbcCuratorRunRepository;
import com.company.bj.agent.memorykb.factory.curator.KnowledgeContentWriter;
import com.company.bj.agent.memorykb.factory.flag.JdbcKnowledgeFlagRepository;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlagRepository;
import com.company.bj.agent.memorykb.factory.item.JdbcKnowledgeItemRepository;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItemRepository;
import com.company.bj.agent.memorykb.factory.provenance.ProvenanceService;
import com.company.bj.agent.memorykb.factory.trace.AgentTraceRepository;
import com.company.bj.agent.memorykb.factory.trace.JdbcAgentTraceRepository;
import com.company.bj.agent.memorykb.knowledge.IngestionService;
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
}
