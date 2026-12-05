package com.company.bj.agent.memorykb.factory.trace;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 运行轨迹采集器。
 *
 * <p><b>为什么用 CopyOnWriteArrayList</b>：AgentScope 把工具调用调度到
 * {@code boundedElastic} 线程上（已实测确认），而一次运行里可能有多个工具并发调用。
 * 采集器会被工具线程写入、被调用线程读取，必须线程安全。
 *
 * <p><b>挂载方式</b>：与 {@code CitationCollector} 一样经
 * {@code RuntimeContext.extras} 送达工具线程 —— 该通道已实测确认可跨线程读取。
 *
 * <p><b>顺序保证</b>：{@link AtomicLong} 序号在记录时分配，
 * 快照时按序号排序 —— 并发调用时也能还原出确定的调用顺序。
 */
public class AgentTraceCollector {

    /** 本次运行的轨迹标识。 */
    private final String traceId;

    /** 带序号的步骤缓冲。 */
    private final List<IndexedStep> recorded = new CopyOnWriteArrayList<>();

    /** 序号分配器。 */
    private final AtomicLong sequence = new AtomicLong();

    /**
     * 构造采集器。
     *
     * @param traceId 本次运行的轨迹标识
     */
    public AgentTraceCollector(String traceId) {
        this.traceId = traceId;
    }

    /**
     * 记录一次工具调用。
     *
     * @param toolName 工具名
     * @param params   调用参数，可为 {@code null}
     * @param result   调用结果摘要，可为 {@code null}
     */
    public void recordStep(String toolName, String params, String result) {
        if (toolName == null || toolName.isBlank()) {
            return;
        }
        recorded.add(new IndexedStep(sequence.incrementAndGet(),
                new TraceStep(toolName, params, result)));
    }

    /**
     * 记录一次降级的工具调用 —— 只记工具名与结果摘要。
     *
     * <p>拿不到参数时走这条路：顺序与工具名仍然保留，
     * 而这两样已足够回答「哪一步开始跑偏」。
     *
     * @param toolName 工具名
     * @param result   结果摘要
     */
    public void recordDegradedStep(String toolName, String result) {
        if (toolName == null || toolName.isBlank()) {
            return;
        }
        recorded.add(new IndexedStep(sequence.incrementAndGet(),
                TraceStep.degraded(toolName, result)));
    }

    /**
     * 产出一条轨迹快照。
     *
     * @param id         轨迹标识
     * @param agentId   发起方标识
     * @param sessionId 会话标识
     * @param input     用户输入
     * @param output    最终输出
     * @param createdAt 运行时间
     * @return 轨迹快照，步骤按调用顺序排列
     */
    public AgentTrace snapshot(String id, String agentId, String sessionId,
                               String input, String output, Instant createdAt) {
        List<TraceStep> steps = recorded.stream()
                .sorted((left, right) -> Long.compare(left.order(), right.order()))
                .map(IndexedStep::step)
                .toList();
        return AgentTrace.of(id, agentId, sessionId, input, steps, output, createdAt);
    }

    /**
     * 已记录的步骤数。
     *
     * @return 步骤数
     */
    public int stepCount() {
        return recorded.size();
    }

    /**
     * 本次运行的轨迹标识。
     *
     * <p>标识在采集器创建时分配 —— 工具线程要能引用到它，
     * 让上报的标记能关联到本次运行。
     *
     * @return 轨迹标识
     */
    public String currentTraceId() {
        return traceId;
    }

    /**
     * 带序号的步骤 —— 序号在写入时分配，保证快照能还原确定顺序。
     *
     * @param order 序号
     * @param step  步骤
     */
    private record IndexedStep(long order, TraceStep step) {
    }
}
