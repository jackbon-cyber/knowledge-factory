package com.company.bj.agent.memorykb.factory.flag;

import static org.assertj.core.api.Assertions.assertThat;

import com.company.bj.agent.memorykb.agent.AgentContextKeys;
import com.company.bj.agent.memorykb.factory.trace.AgentTraceCollector;
import io.agentscope.core.agent.RuntimeContext;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 缺口标记上报工具测试。
 */
class ReportKnowledgeGapToolTest {

    /**
     * 记录每次保存的标记，替代真实仓储。
     */
    private static class RecordingFlagRepository implements KnowledgeFlagRepository {

        /** 保存下来的标记。 */
        private final List<KnowledgeFlag> saved = new ArrayList<>();

        @Override
        public void save(KnowledgeFlag flag) {
            saved.add(flag);
        }

        @Override
        public Optional<KnowledgeFlag> findById(String id) {
            return saved.stream().filter(flag -> flag.id().equals(id)).findFirst();
        }

        @Override
        public List<KnowledgeFlag> findByStatus(FlagStatus status) {
            return saved.stream().filter(flag -> flag.status() == status).toList();
        }

        @Override
        public boolean updateStatus(String id, FlagStatus newStatus) {
            return true;
        }
    }

    /**
     * 合法上报写入一条待处理标记。
     */
    @Test
    @DisplayName("合法上报写入一条待处理标记")
    void validReportSavesPendingFlag() {
        RecordingFlagRepository repository = new RecordingFlagRepository();
        ReportKnowledgeGapTool tool = new ReportKnowledgeGapTool("business-agent", repository);

        String result = tool.reportGap("知识库里没有营收口径的说明", "缺失",
                "建议补充 A 口径", null);

        assertThat(result).contains("缺口已记录");
        assertThat(repository.saved).hasSize(1);
        KnowledgeFlag flag = repository.saved.get(0);
        assertThat(flag.status()).isEqualTo(FlagStatus.PENDING);
        assertThat(flag.issueType()).isEqualTo(IssueType.MISSING);
        assertThat(flag.description()).isEqualTo("知识库里没有营收口径的说明");
        assertThat(flag.suggestion()).isEqualTo("建议补充 A 口径");
        assertThat(flag.agentId()).isEqualTo("business-agent");
    }

    /**
     * 缺少问题描述的上报被拒绝。
     */
    @Test
    @DisplayName("缺少问题描述的上报被拒绝")
    void blankDescriptionRejected() {
        RecordingFlagRepository repository = new RecordingFlagRepository();
        ReportKnowledgeGapTool tool = new ReportKnowledgeGapTool("business-agent", repository);

        String result = tool.reportGap("  ", "缺失", null, null);

        assertThat(result).contains("拒绝");
        assertThat(result).contains("问题描述");
        assertThat(repository.saved).isEmpty();
    }

    /**
     * 非法的问题类型被拒绝。
     */
    @Test
    @DisplayName("非法的问题类型被拒绝")
    void illegalIssueTypeRejected() {
        RecordingFlagRepository repository = new RecordingFlagRepository();
        ReportKnowledgeGapTool tool = new ReportKnowledgeGapTool("business-agent", repository);

        String result = tool.reportGap("缺一条口径", "SOMETHING", null, null);

        assertThat(result).contains("拒绝");
        assertThat(repository.saved).isEmpty();
    }

    /**
     * 上报关联到本次运行的轨迹标识。
     */
    @Test
    @DisplayName("上报关联到本次运行的轨迹标识")
    void reportAssociatesWithTrace() {
        RecordingFlagRepository repository = new RecordingFlagRepository();
        ReportKnowledgeGapTool tool = new ReportKnowledgeGapTool("business-agent", repository);
        AgentTraceCollector collector = new AgentTraceCollector("trace-42");
        RuntimeContext context = RuntimeContext.builder()
                .put(AgentContextKeys.TRACE_COLLECTOR, collector)
                .build();

        tool.reportGap("缺一条口径", "缺失", null, context);

        assertThat(repository.saved).hasSize(1);
        assertThat(repository.saved.get(0).traceId()).isEqualTo("trace-42");
    }

    /**
     * 上报本身失败时不抛出异常，且给出可继续的提示 ——
     * 业务不能因为上报失败而停摆。
     */
    @Test
    @DisplayName("上报失败时不抛异常且给出可继续的提示")
    void failingReportDoesNotThrow() {
        KnowledgeFlagRepository failing = new KnowledgeFlagRepository() {
            @Override
            public void save(KnowledgeFlag flag) {
                throw new IllegalStateException("数据库不可用");
            }

            @Override
            public Optional<KnowledgeFlag> findById(String id) {
                return Optional.empty();
            }

            @Override
            public List<KnowledgeFlag> findByStatus(FlagStatus status) {
                return List.of();
            }

            @Override
            public boolean updateStatus(String id, FlagStatus newStatus) {
                return false;
            }
        };
        ReportKnowledgeGapTool tool = new ReportKnowledgeGapTool("business-agent", failing);

        String result = tool.reportGap("缺一条口径", "缺失", null, null);

        assertThat(result).contains("上报失败");
        assertThat(result).contains("继续完成任务");
    }

    /**
     * 上报会被记进运行轨迹 —— 策展要能看到「当时怎么错的」。
     */
    @Test
    @DisplayName("上报会被记进运行轨迹")
    void reportIsRecordedInTrace() {
        RecordingFlagRepository repository = new RecordingFlagRepository();
        ReportKnowledgeGapTool tool = new ReportKnowledgeGapTool("business-agent", repository);
        AgentTraceCollector collector = new AgentTraceCollector("trace-1");
        RuntimeContext context = RuntimeContext.builder()
                .put(AgentContextKeys.TRACE_COLLECTOR, collector)
                .build();

        tool.reportGap("缺一条口径", "缺失", null, context);

        assertThat(collector.stepCount()).isEqualTo(1);
        var trace = collector.snapshot("trace-1", "business-agent", "s1", "问题",
                "回答", Instant.now());
        assertThat(trace.steps().get(0).toolName()).isEqualTo("report_knowledge_gap");
    }
}
