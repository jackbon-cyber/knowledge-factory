package com.company.bj.agent.memorykb.factory.trace;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

/**
 * 运行轨迹仓储测试。
 */
class JdbcAgentTraceRepositoryTest {

    /** 轨迹仓储。 */
    private JdbcAgentTraceRepository repository;

    /**
     * 每个用例前重建干净的表。
     */
    @BeforeEach
    void setUp() {
        DataSource dataSource = new SimpleDriverDataSource(new org.h2.Driver(),
            "jdbc:h2:mem:tracetest;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP TABLE IF EXISTS kb_agent_trace");
        jdbc.execute("""
            CREATE TABLE kb_agent_trace (
                id VARCHAR(36) PRIMARY KEY,
                agent_id VARCHAR(128) NOT NULL,
                session_id VARCHAR(128) NOT NULL,
                input TEXT NOT NULL,
                steps CLOB,
                output TEXT,
                created_at TIMESTAMP NOT NULL
            )""");
        repository = new JdbcAgentTraceRepository(dataSource, new ObjectMapper());
    }

    /**
     * 按标识查询返回完整工具调用链。
     */
    @Test
    @DisplayName("按标识查询返回完整工具调用链")
    void findByIdReturnsFullCallChain() {
        repository.save(trace("tr1", List.of(
                new TraceStep("search_knowledge", "query=营收", "命中 2 条"),
                new TraceStep("report_knowledge_gap", "description=缺口径", "已记录"))));

        AgentTrace found = repository.findById("tr1").orElseThrow();

        assertThat(found.steps()).hasSize(2);
        assertThat(found.steps().get(0).toolName()).isEqualTo("search_knowledge");
        assertThat(found.steps().get(0).params()).isEqualTo("query=营收");
        assertThat(found.steps().get(1).toolName()).isEqualTo("report_knowledge_gap");
    }

    /**
     * 工具调用链保留顺序 —— 策展要靠它还原「哪一步开始跑偏」。
     */
    @Test
    @DisplayName("工具调用链保留顺序")
    void callChainKeepsOrder() {
        repository.save(trace("tr1", List.of(
                new TraceStep("first", null, "r1"),
                new TraceStep("second", null, "r2"),
                new TraceStep("third", null, "r3"))));

        List<TraceStep> steps = repository.findById("tr1").orElseThrow().steps();

        assertThat(steps).extracting(TraceStep::toolName)
                .containsExactly("first", "second", "third");
    }

    /**
     * 按标识集合批量查询，可由标记反查轨迹。
     */
    @Test
    @DisplayName("按标识集合批量查询可由标记反查轨迹")
    void findByIdsReturnsTraces() {
        repository.save(trace("tr1", List.of()));
        repository.save(trace("tr2", List.of()));

        List<AgentTrace> found = repository.findByIds(List.of("tr1", "tr2"));

        assertThat(found).hasSize(2);
    }

    /**
     * 按标识集合批量查询时，空集合返回空结果。
     */
    @Test
    @DisplayName("按标识集合批量查询时空集合返回空结果")
    void findByEmptyIdsReturnsEmpty() {
        assertThat(repository.findByIds(List.of())).isEmpty();
    }

    /**
     * 按发起方标识查询轨迹。
     */
    @Test
    @DisplayName("按发起方标识查询轨迹")
    void findByAgentIdReturnsTraces() {
        repository.save(trace("tr1", List.of()));
        AgentTrace other = new AgentTrace("tr2", "other-agent", "s1", "q",
                List.of(), "a", Instant.now());
        repository.save(other);

        List<AgentTrace> found = repository.findByAgentId("business-agent");

        assertThat(found).hasSize(1);
        assertThat(found.get(0).id()).isEqualTo("tr1");
    }

    /**
     * 构造一条测试用轨迹。
     *
     * @param id    标识
     * @param steps 工具调用链
     * @return 轨迹
     */
    private AgentTrace trace(String id, List<TraceStep> steps) {
        return AgentTrace.of(id, "business-agent", "s1", "营收是多少", steps,
                "需要核实", Instant.now());
    }
}
