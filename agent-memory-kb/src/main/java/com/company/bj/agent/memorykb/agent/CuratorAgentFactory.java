package com.company.bj.agent.memorykb.agent;

import com.company.bj.agent.memorykb.config.AgentProperties;
import com.company.bj.agent.memorykb.factory.curator.CuratorService;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.model.Model;
import io.agentscope.core.state.InMemoryAgentStateStore;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import io.agentscope.core.tool.Toolkit;
import java.util.List;

/**
 * 策展智能体工厂 —— 知识库的<b>唯一写入点</b>。
 *
 * <p><b>与业务智能体严格分离</b>：业务轨拿到的工具集里没有任何写库工具，
 * 策展轨才有。这是「干活的不改库，改库的不干活」纪律的落地方式
 * （见 design.md D1）。
 *
 * <p>策展工具暴露三个动作，与文章描述的策展职责一一对应：
 * <ul>
 *   <li>读待处理标记；</li>
 *   <li>读相关运行轨迹；</li>
 *   <li>回到原始信源找权威版本，再写入知识库。</li>
 * </ul>
 */
public class CuratorAgentFactory {

    /** 策展智能体配置。 */
    private final AgentProperties props;

    /** 对话模型。 */
    private final Model model;

    /** 策展服务。 */
    private final CuratorService curator;

    /**
     * 构造策展智能体工厂。
     *
     * @param props   智能体配置
     * @param model   对话模型
     * @param curator 策展服务
     */
    public CuratorAgentFactory(AgentProperties props, Model model, CuratorService curator) {
        this.props = props;
        this.model = model;
        this.curator = curator;
    }

    /**
     * 装配策展智能体。
     *
     * @return 装配好的策展智能体
     */
    public ReActAgent create() {
        Toolkit toolkit = new Toolkit();
        toolkit.registerTool(new CuratorTool(curator));

        return ReActAgent.builder()
            .name(props.getName() + "-curator")
            .sysPrompt(CURATOR_SYSTEM_PROMPT)
            .model(model)
            .toolkit(toolkit)
            .maxIters(props.getMaxIters())
            .stateStore(new InMemoryAgentStateStore())
            .defaultSessionId(props.getName() + "-curator")
            .build();
    }

    /**
     * 策展智能体的系统提示词。
     *
     * <p>明确写入纪律，让模型知道自己的边界：只按权威信源修，
     * 找不到权威出处就报告缺口而不是自己编。
     */
    private static final String CURATOR_SYSTEM_PROMPT = """
        你是知识库的后台策展智能体。你的职责是把业务轨上报的知识缺口修复成正式知识。

        工作顺序：
        1. 调用 curate_pending_flags 查看待处理的缺口标记；
        2. 调用 read_flag_trace 读该标记关联的运行轨迹，理解当时实际是怎么用的；
        3. 调用 read_authoritative_source 回到原始信源找权威版本；
        4. 若找不到权威信源，不要自行编造内容，保留标记为待处理并说明原因；
        5. 找到权威版本后调用 apply_curation 写入知识库。

        纪律：
        - 你是知识库的唯一写入点，业务智能体只能读取；
        - 没有权威出处就不写 —— 宁可这条缺口多等一轮；
        - 一个标记对应一条知识，不要顺手改别的条目；
        - 写入时必须带溯源引用，指明内容来自哪个信源。
        """;

    /**
     * 策展工具：把策展能力暴露给模型。
     */
    public static class CuratorTool {

        /** 策展服务。 */
        private final CuratorService curator;

        /**
         * 构造策展工具。
         *
         * @param curator 策展服务
         */
        public CuratorTool(CuratorService curator) {
            this.curator = curator;
        }

        /**
         * 列出待处理的缺口标记。
         *
         * @param limit 本次最多处理的条数
         * @return 待处理标记的摘要文本
         */
        @Tool(name = "curate_pending_flags",
            description = "列出知识库中待处理的缺口标记，按上报时间从早到晚排列。")
        public String curatePendingFlags(
            @ToolParam(name = "limit", description = "本次最多处理的标记数", required = false)
            Integer limit) {
            var run = curator.curatePending(limit == null || limit <= 0 ? 1 : limit);
            return "本次策展处理了 " + run.flagsProcessed().size() + " 条标记，"
                    + "更新了 " + run.knowledgeUpdated().size() + " 条知识，"
                    + "运行状态 " + run.status();
        }

        /**
         * 读某条标记关联的运行轨迹。
         *
         * @param flagId 标记标识
         * @return 轨迹摘要文本
         */
        @Tool(name = "read_flag_trace",
            description = "读取某条缺口标记关联的运行轨迹，看当时实际调用了哪些工具。")
        public String readFlagTrace(
            @ToolParam(name = "flag_id", description = "缺口标记标识") String flagId) {
            List<String> insights = curator.traceInsightsFor(flagId);
            return insights.isEmpty()
                    ? "该标记没有关联的运行轨迹。"
                    : String.join("\n", insights);
        }

        /**
         * 读某主题的权威原始信源。
         *
         * @param topic 主题
         * @return 权威信源内容，无权威信源时返回明确说明
         */
        @Tool(name = "read_authoritative_source",
            description = "按主题回到原始信源查找权威版本。找不到权威信源时不要自行编造。")
        public String readAuthoritativeSource(
            @ToolParam(name = "topic", description = "知识主题") String topic) {
            return curator.authoritativeSourceContent(topic);
        }

        /**
         * 应用策展方案，写入知识库。
         *
         * @param flagId 标记标识
         * @param title  知识标题
         * @param content 知识正文
         * @param sourceId 权威信源标识
         * @return 写入结果说明
         */
        @Tool(name = "apply_curation",
            description = "把策展方案写入知识库。仅在已读到权威信源后调用。")
        public String applyCuration(
            @ToolParam(name = "flag_id", description = "缺口标记标识") String flagId,
            @ToolParam(name = "title", description = "知识标题") String title,
            @ToolParam(name = "content", description = "知识正文") String content,
            @ToolParam(name = "source_id", description = "权威信源标识") String sourceId) {
            return curator.applyCuration(flagId, title, content, sourceId);
        }
    }
}
