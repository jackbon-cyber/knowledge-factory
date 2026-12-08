package com.company.bj.agent.memorykb.factory.flag;

import com.company.bj.agent.memorykb.agent.AgentContextKeys;
import com.company.bj.agent.memorykb.factory.domain.KnowledgeDomain;
import com.company.bj.agent.memorykb.factory.trace.AgentTraceCollector;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 缺口标记上报工具。
 *
 * <p><b>给业务智能体的唯一新能力</b> —— 让它能表达「我找不到」或「这个不对」。
 * 上报后业务<b>不中断</b>：工具返回一句话让模型继续把活干完，
 * 最终输出里带「需核实」提示（见 spec「上报缺口后业务不中断」）。
 *
 * <p><b>为什么不自动判断该不该上报</b>：自动判断需要判断力，
 * 成本高且不可靠。给一个上报工具，让模型自己决定何时上报 ——
 * 上报方正是看到问题的人，他最清楚哪里不对。
 *
 * <p><b>工具不写知识库</b>：它只写标记表。知识库的写入权只在策展侧（design.md D1）。
 */
public class ReportKnowledgeGapTool {

    private static final Logger log = LoggerFactory.getLogger(ReportKnowledgeGapTool.class);

    /** 缺描述时的返回文本。 */
    private static final String REJECT_BLANK_DESCRIPTION = "上报被拒绝：问题描述不能为空。";

    /** 缺描述时的返回文本。 */
    private static final String REJECT_BLANK_TYPE = "上报被拒绝：问题类型必须是「缺失」或「错误」。";

    /** 成功时的返回文本。 */
    private static final String ACCEPTED = "缺口已记录，后台策展会处理它。请继续完成任务，"
            + "并在最终回答中提示该部分需核实。";

    /** 上报方标识 —— 来自智能体的注册信息，不是配置里的智能体名。 */
    private final String agentId;

    /** 业务域标识 —— 来自智能体的注册信息。 */
    private final String domainId;

    /** 标记仓储。 */
    private final KnowledgeFlagRepository repository;

    /**
     * 构造上报工具。
     *
     * @param agentId    上报方标识
     * @param repository 标记仓储
     */
    public ReportKnowledgeGapTool(String agentId, KnowledgeFlagRepository repository) {
        this(agentId, null, repository);
    }

    /**
     * 构造上报工具 —— 指定业务域。
     *
     * <p><b>上报方标识与域标识都来自注册信息</b>：这两个值回答
     * 「这条缺口是谁报的、属于哪个域」。若从配置里的智能体名反推，
     * 两个接入方会共用同一个上报方标识 ——
     * 而「谁的缺口」恰恰是判断「该不该进共享库」的唯一依据。
     *
     * @param agentId    上报方标识
     * @param domainId   业务域标识；为 {@code null} 或空白时归入缺省域
     * @param repository 标记仓储
     */
    public ReportKnowledgeGapTool(String agentId, String domainId,
                                  KnowledgeFlagRepository repository) {
        this.agentId = agentId;
        this.domainId = KnowledgeDomain.normalize(domainId);
        this.repository = repository;
    }

    /**
     * 上报一条知识缺口。
     *
     * <p>上报失败时也返回可继续的文本 —— 上报本身的问题不该让业务停摆。
     *
     * @param description 问题描述：哪里不对
     * @param issueType  问题类型：缺失或错误
     * @param suggestion 修正建议，可为 {@code null}
     * @param context    运行时上下文，用于取关联的运行标识
     * @return 给模型看的处理结果
     */
    @Tool(name = "report_knowledge_gap",
        description = "当检索知识库未命中所需内容，或命中内容与已知事实不符时，"
            + "调用本工具上报一条知识缺口。description 写清「哪里不对」，"
            + "issue_type 取「缺失」（没这条）或「错误」（有但不对），"
            + "suggestion 可选（我建议改成什么）。上报后请继续完成任务。")
    public String reportGap(
        @ToolParam(name = "description", description = "哪里不对：缺什么，或哪条不对") String description,
        @ToolParam(name = "issue_type", description = "缺失 或 错误") String issueType,
        @ToolParam(name = "suggestion", description = "可选：我建议改成什么",
            required = false) String suggestion,
        RuntimeContext context) {

        if (description == null || description.isBlank()) {
            return REJECT_BLANK_DESCRIPTION;
        }

        IssueType type;
        try {
            type = IssueType.parse(issueType);
        } catch (IllegalArgumentException e) {
            return REJECT_BLANK_TYPE;
        }

        String traceId = currentTraceId(context);
        try {
            KnowledgeFlag flag = KnowledgeFlag.pending(
                    UUID.randomUUID().toString(), agentId, domainId, traceId, type,
                    description.trim(), suggestion, Instant.now());
            repository.save(flag);
            recordToolCall(context, description);
            return ACCEPTED;
        } catch (RuntimeException e) {
            // 上报失败必须记录 —— 静默吞掉会让「缺口被发现」这件事凭空消失
            log.warn("缺口上报失败：{}", e.getMessage());
            return "缺口上报失败，但请继续完成任务，并在最终回答中提示该部分需核实。";
        }
    }

    /**
     * 取出本次运行的轨迹标识。
     *
     * <p>轨迹标识存在 {@code RuntimeContext.extras} 里 —— 该通道已实测确认可跨线程读取。
     *
     * @param context 运行时上下文
     * @return 轨迹标识，取不到时为空
     */
    private String currentTraceId(RuntimeContext context) {
        if (context == null) {
            return null;
        }
        Object collector = context.getExtra().get(AgentContextKeys.TRACE_COLLECTOR);
        if (collector instanceof AgentTraceCollector traceCollector) {
            return traceCollector.currentTraceId();
        }
        return null;
    }

    /**
     * 把这次上报记进运行轨迹。
     *
     * @param context     运行时上下文
     * @param description 问题描述
     */
    private void recordToolCall(RuntimeContext context, String description) {
        if (context == null) {
            return;
        }
        Object collector = context.getExtra().get(AgentContextKeys.TRACE_COLLECTOR);
        if (collector instanceof AgentTraceCollector traceCollector) {
            traceCollector.recordStep("report_knowledge_gap",
                    "description=" + description, "已记录");
        }
    }
}
