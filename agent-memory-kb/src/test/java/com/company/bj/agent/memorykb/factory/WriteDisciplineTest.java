package com.company.bj.agent.memorykb.factory;

import static org.assertj.core.api.Assertions.assertThat;

import com.company.bj.agent.memorykb.agent.AgentFactory;
import com.company.bj.agent.memorykb.agent.CuratorAgentFactory;
import com.company.bj.agent.memorykb.config.AgentProperties;
import com.company.bj.agent.memorykb.factory.curator.CuratorRunRepository;
import com.company.bj.agent.memorykb.factory.curator.CuratorService;
import com.company.bj.agent.memorykb.factory.curator.JdbcCuratorRunRepository;
import com.company.bj.agent.memorykb.factory.flag.JdbcKnowledgeFlagRepository;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlagRepository;
import com.company.bj.agent.memorykb.factory.flag.ReportKnowledgeGapTool;
import com.company.bj.agent.memorykb.factory.item.JdbcKnowledgeItemRepository;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItemRepository;
import com.company.bj.agent.memorykb.factory.provenance.ProvenanceService;
import com.company.bj.agent.memorykb.factory.trace.AgentTraceRepository;
import com.company.bj.agent.memorykb.factory.trace.JdbcAgentTraceRepository;
import com.company.bj.agent.memorykb.knowledge.KnowledgeRetriever;
import com.company.bj.agent.memorykb.knowledge.model.RetrievedChunk;
import com.company.bj.agent.memorykb.memory.LongTermStore;
import com.company.bj.agent.memorykb.memory.MemoryRecord;
import com.company.bj.agent.memorykb.memory.ScopeResolver;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import reactor.core.publisher.Flux;

/**
 * 写入纪律的结构性验证测试。
 *
 * <p><b>这是整套架构最核心的一条纪律</b>：干活的不改库，改库的不干活。
 *
 * <p>纪律靠<b>工具装配隔离</b>保证，而不是运行时检查 ——
 * 不装配 = 物理上不具备这个能力，不存在「忘了检查」的可能。
 * 本测试直接检查工具集合，从结构上验证这一点。
 */
class WriteDisciplineTest {

    /** 智能体配置。 */
    private AgentProperties props;

    /** 标记仓储。 */
    private KnowledgeFlagRepository flagRepository;

    /** 条目仓储。 */
    private KnowledgeItemRepository itemRepository;

    /** 轨迹仓储。 */
    private AgentTraceRepository traceRepository;

    /** 运行记录仓储。 */
    private CuratorRunRepository runRepository;

    /** 信源服务。 */
    private ProvenanceService provenance;

    /**
     * 每个用例前重建干净的表与依赖。
     */
    @BeforeEach
    void setUp() {
        DataSource dataSource = new SimpleDriverDataSource(new org.h2.Driver(),
            "jdbc:h2:mem:discipline;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP TABLE IF EXISTS kb_flag");
        jdbc.execute("DROP TABLE IF EXISTS kb_knowledge_item");
        jdbc.execute("DROP TABLE IF EXISTS kb_agent_trace");
        jdbc.execute("DROP TABLE IF EXISTS kb_curator_run");
        jdbc.execute("""
            CREATE TABLE kb_flag (
                id VARCHAR(36) PRIMARY KEY, agent_id VARCHAR(128) NOT NULL,
                domain_id VARCHAR(64) NOT NULL DEFAULT 'default',
                trace_id VARCHAR(36), issue_type VARCHAR(16) NOT NULL,
                description TEXT NOT NULL, suggestion TEXT, status VARCHAR(16) NOT NULL,
                created_at TIMESTAMP NOT NULL)""");
        jdbc.execute("""
            CREATE TABLE kb_knowledge_item (
                id VARCHAR(36) PRIMARY KEY, document_id VARCHAR(128) NOT NULL,
                domain_id VARCHAR(64) NOT NULL DEFAULT 'default',
                type VARCHAR(16) NOT NULL, title VARCHAR(256) NOT NULL, version INT NOT NULL,
                effective_from TIMESTAMP NOT NULL, status VARCHAR(16) NOT NULL,
                source_refs CLOB, updated_at TIMESTAMP NOT NULL)""");
        jdbc.execute("""
            CREATE TABLE kb_agent_trace (
                id VARCHAR(36) PRIMARY KEY, agent_id VARCHAR(128) NOT NULL,
                session_id VARCHAR(128) NOT NULL, input TEXT NOT NULL, steps CLOB,
                output TEXT, created_at TIMESTAMP NOT NULL)""");
        jdbc.execute("""
            CREATE TABLE kb_curator_run (
                id VARCHAR(36) PRIMARY KEY, started_at TIMESTAMP NOT NULL,
                finished_at TIMESTAMP, flags_processed CLOB, knowledge_updated CLOB,
                domain_ids CLOB, status VARCHAR(16), approval_gate_enabled BOOLEAN)""");

        ObjectMapper mapper = new ObjectMapper();
        flagRepository = new JdbcKnowledgeFlagRepository(dataSource);
        itemRepository = new JdbcKnowledgeItemRepository(dataSource, mapper);
        traceRepository = new JdbcAgentTraceRepository(dataSource, mapper);
        runRepository = new JdbcCuratorRunRepository(dataSource, mapper);
        provenance = new ProvenanceService();

        props = new AgentProperties();
        props.setName("knowledge-agent");
    }

    /**
     * 业务智能体的工具集合里没有任何写知识库的工具。
     *
     * <p>这正是「干活的不改库」的落地方式 —— 不是靠提示词里的君子协定，
     * 而是工具集合里根本没有那个能力。
     */
    @Test
    @DisplayName("业务智能体工具集合中不含任何写知识库的工具")
    void businessAgentHasNoKnowledgeWriteTool() {
        AgentFactory factory = new AgentFactory(props, stubModel(), stubRetriever(),
                stubLongTermStore(), new ScopeResolver(), flagRepository);

        List<String> toolNames = toolNamesOf(factory.create());

        assertThat(toolNames).contains("search_knowledge");
        assertThat(toolNames).contains("report_knowledge_gap");
        // 关键断言：业务轨没有任何写库的入口
        assertThat(toolNames).noneMatch(this::isKnowledgeWriteTool);
    }

    /**
     * 不装配标记仓储时，业务智能体工具集合与引入知识工厂之前一致 ——
     * 向后兼容，旧代码能与新代码共存。
     */
    @Test
    @DisplayName("不装配标记仓储时工具集合保持向后兼容")
    void businessAgentStaysBackwardCompatibleWithoutFlagRepository() {
        AgentFactory factory = new AgentFactory(props, stubModel(), stubRetriever(),
                stubLongTermStore(), new ScopeResolver());

        List<String> toolNames = toolNamesOf(factory.create());

        assertThat(toolNames).contains("search_knowledge");
        assertThat(toolNames).doesNotContain("report_knowledge_gap");
    }

    /**
     * 策展智能体才有写知识库的工具。
     */
    @Test
    @DisplayName("策展智能体才有写知识库的工具")
    void curatorAgentHasKnowledgeWriteTool() {
        CuratorService curator = new CuratorService(flagRepository, traceRepository, itemRepository,
                runRepository, provenance, null);
        CuratorAgentFactory factory = new CuratorAgentFactory(props, stubModel(), curator);

        List<String> toolNames = toolNamesOf(factory.create());

        assertThat(toolNames).contains("apply_curation");
        assertThat(toolNames).contains("curate_pending_flags");
        assertThat(toolNames).contains("read_flag_trace");
        assertThat(toolNames).contains("read_authoritative_source");
    }

    /**
     * 写知识库的方法只存在于策展侧，不在业务侧的任何类里。
     */
    @Test
    @DisplayName("写知识库的方法只存在于策展侧")
    void writePathOnlyExistsOnCuratorSide() {
        List<String> curatorWriteMethods = methodNamesOf(CuratorService.class);
        assertThat(curatorWriteMethods).contains("applyCuration");

        // 业务侧的上报工具没有任何写知识库的方法
        List<String> reportToolMethods = methodNamesOf(ReportKnowledgeGapTool.class);
        assertThat(reportToolMethods).noneMatch(name ->
                name.toLowerCase().contains("knowledge") && name.toLowerCase().contains("write"));
    }

    /**
     * 阶段二的审核端点与调度器都不装配为 Agent 工具 ——
     * 审核是<b>人</b>的职责，不该是模型能触发的动作。
     *
     * <p>这是「业务智能体对知识库只读」纪律在阶段二的延续：
     * 新增能力不能成为绕过纪律的后门。
     */
    @Test
    @DisplayName("审核与调度能力不装配为 Agent 工具")
    void approvalAndSchedulingAreNotAgentTools() {
        // 业务智能体：仍然没有任何写库工具
        AgentFactory factory = new AgentFactory(props, stubModel(), stubRetriever(),
                stubLongTermStore(), new ScopeResolver(), flagRepository);
        List<String> businessTools = toolNamesOf(factory.create());

        assertThat(businessTools).noneMatch(this::isKnowledgeWriteTool);
        assertThat(businessTools).noneMatch(name ->
                name.toLowerCase().contains("approve")
                        || name.toLowerCase().contains("reject")
                        || name.toLowerCase().contains("approval"));
    }

    /**
     * 审核服务不是 Agent 工具 —— 它只能通过 HTTP 端点被调用。
     *
     * <p>结构性断言：审核与调度相关类都不在 {@code AgentFactory} 的工具装配路径上。
     */
    @Test
    @DisplayName("审核与调度类不在 Agent 工具装配路径上")
    void approvalClassesAreNotOnToolAssemblyPath() {
        // 业务智能体的工具工厂参数里不包含任何审核/调度组件
        List<Class<?>> factoryParamTypes = List.of(
                AgentFactory.class.getDeclaredConstructors()[0].getParameterTypes());

        assertThat(factoryParamTypes).noneMatch(type ->
                type.getSimpleName().contains("Approval")
                        || type.getSimpleName().contains("Scheduler")
                        || type.getSimpleName().contains("Lock"));
    }

    /**
     * 判断工具名是否是「写知识库」的工具。
     *
     * @param name 工具名
     * @return 是否为写库工具
     */
    private boolean isKnowledgeWriteTool(String name) {
        String lower = name.toLowerCase();
        boolean writes = lower.contains("apply") || lower.contains("write")
                || lower.contains("update") || lower.contains("delete") || lower.contains("curate");
        boolean touchesKnowledge = lower.contains("knowledge") || lower.contains("curation");
        return writes && touchesKnowledge;
    }

    /**
     * 取智能体的工具名列表。
     *
     * @param agent 智能体
     * @return 工具名列表
     */
    private List<String> toolNamesOf(ReActAgent agent) {
        try {
            Object toolkit = agent.getClass().getMethod("getToolkit").invoke(agent);
            Object names = toolkit.getClass().getMethod("getToolNames").invoke(toolkit);
            return new ArrayList<>((java.util.Set<String>) names);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("读取工具集合失败", e);
        }
    }

    /**
     * 取某个类的公开方法名列表。
     *
     * @param type 类
     * @return 方法名列表
     */
    private List<String> methodNamesOf(Class<?> type) {
        List<String> names = new ArrayList<>();
        for (Method method : type.getDeclaredMethods()) {
            names.add(method.getName());
        }
        return names;
    }

    /**
     * 构造一个不做真实调用的模型。
     *
     * @return 模型
     */
    private Model stubModel() {
        return new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools,
                GenerateOptions options) {
                return Flux.just(ChatResponse.builder()
                    .id("stub")
                    .content(List.of((ContentBlock) TextBlock.builder().text("ok").build()))
                    .build());
            }

            @Override
            public String getModelName() {
                return "stub";
            }
        };
    }

    /**
     * 构造一个空的检索端口。
     *
     * @return 检索端口
     */
    private KnowledgeRetriever stubRetriever() {
        return (query, filters, logic, topK, scoreThreshold) -> List.<RetrievedChunk>of();
    }

    /**
     * 构造一个空的长期记忆存储。
     *
     * @return 长期记忆存储
     */
    private LongTermStore stubLongTermStore() {
        return new LongTermStore() {
            @Override
            public MemoryRecord remember(String content) {
                throw new UnsupportedOperationException("测试不需要长期记忆");
            }

            @Override
            public MemoryRecord remember(String content, double weight) {
                throw new UnsupportedOperationException("测试不需要长期记忆");
            }

            @Override
            public Optional<MemoryRecord> find(String id) {
                return Optional.empty();
            }

            @Override
            public List<MemoryRecord> search(String query, int topK) {
                return List.of();
            }

            @Override
            public List<MemoryRecord> list(int topK) {
                return List.of();
            }

            @Override
            public boolean forget(String id) {
                return false;
            }

            @Override
            public List<MemoryRecord> archived(int topK) {
                return List.of();
            }

            @Override
            public Optional<MemoryRecord> consolidate(List<String> ids) {
                return Optional.empty();
            }
        };
    }
}
