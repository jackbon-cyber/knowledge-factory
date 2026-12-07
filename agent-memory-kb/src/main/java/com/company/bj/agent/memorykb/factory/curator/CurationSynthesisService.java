package com.company.bj.agent.memorykb.factory.curator;

import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlag;
import com.company.bj.agent.memorykb.factory.provenance.ProvenanceService;
import com.company.bj.agent.memorykb.factory.provenance.SourceAuthority;
import com.company.bj.agent.memorykb.factory.provenance.SourceConflict;
import com.company.bj.agent.memorykb.factory.provenance.SourceRef;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 跨条目归纳服务 —— 把多条相关标记汇聚成一条知识。
 *
 * <p><b>这是策展轨相对业务轨的核心增量</b>。阶段一 D8 明确把跨条目归纳
 * 留到阶段三，理由是「需要多条标记累积才有意义」—— 阶段一走单条处理，
 * 知识库的增长速度受限于人工策展节奏，而不是问题暴露速度。
 *
 * <p><b>冲突只记录，不裁决</b>（见 design.md D3）：多条标记对同一事实给出
 * 不同主张时，系统记录冲突并<b>不产出条目</b>。理由与阶段一一致 ——
 * 静默选取其一就丢掉了「引用的是哪条」的线索。
 * 更重要的是阶段二的审核闸门已经建好了，人工判断的落点已经存在，
 * 这里再造一套裁决机制就是重复建设。
 */
public class CurationSynthesisService {

    private static final Logger log = LoggerFactory.getLogger(CurationSynthesisService.class);

    /** 信源服务 —— 用于记录冲突与取裁决结论。 */
    private final ProvenanceService provenance;

    /**
     * 构造归纳服务。
     *
     * @param provenance 信源服务
     */
    public CurationSynthesisService(ProvenanceService provenance) {
        this.provenance = provenance;
    }

    /**
     * 按主题分组待处理标记。
     *
     * @param flags 待处理标记列表
     * @return 分组结果，每组含主题与参与标记
     */
    public List<FlagGroup> groupByTopic(List<KnowledgeFlag> flags) {
        List<String> topics = new ArrayList<>();
        for (KnowledgeFlag flag : flags) {
            topics.add(flag.description());
        }
        var groups = CurationGrouping.groupByTopic(topics);

        List<FlagGroup> result = new ArrayList<>();
        for (var entry : groups.entrySet()) {
            List<KnowledgeFlag> members = new ArrayList<>();
            for (int index : entry.getValue()) {
                members.add(flags.get(index));
            }
            result.add(new FlagGroup(entry.getKey(), members));
        }
        return result;
    }

    /**
     * 归纳一组标记。
     *
     * <p><b>单条不归纳</b> —— 一条标记没有「跨条目」可言，
     * 交给单条处理路径。
     *
     * @param group    一组同主题标记
     * @param sources  各标记对应的权威信源标识（按标记标识索引），
     *                 缺失的标记视为无信源、不参与溯源合并
     * @param now      当前时刻
     * @return 归纳结果
     */
    public SynthesisResult synthesize(FlagGroup group, java.util.Map<String, String> sources,
                                      Instant now) {
        if (group.members().size() < 2) {
            return SynthesisResult.notApplicable("只有一条标记，不构成跨条目归纳");
        }

        String topic = group.topic();

        // 冲突检测：同一主题下各标记的「修正建议」不同 → 主张不一致。
        // 标记的建议为空时不算主张 —— 没有主张就没有冲突。
        Optional<SourceConflict> conflict = detectConflict(topic, group, now);
        if (conflict.isPresent()) {
            log.info("主题 {} 的跨条目归纳检测到主张冲突，记录冲突但不产出条目", topic);
            return SynthesisResult.conflicted(group, conflict.get());
        }

        // 合并溯源引用 —— 各标记的权威信源引用全部保留，
        // 外加该主题已裁决冲突的结论（若有）。
        List<SourceRef> refs = mergeSourceRefs(group, sources, now);
        if (refs.isEmpty()) {
            return SynthesisResult.notApplicable("归纳组内没有可用的溯源引用");
        }

        String title = topic;
        String content = buildContent(group);
        List<String> flagIds = new ArrayList<>();
        for (KnowledgeFlag flag : group.members()) {
            flagIds.add(flag.id());
        }
        return SynthesisResult.synthesized(group, title, content, refs, flagIds);
    }

    /**
     * 检测同主题下各标记的主张冲突。
     *
     * <p><b>判据是「建议正文不同」</b> —— 两个标记对同一主题给出不同的修正内容，
     * 说明它们对「这条知识该是什么」有不同主张。
     *
     * @param topic 主题
     * @param group 标记组
     * @param now   当前时刻
     * @return 冲突记录，无冲突时为空
     */
    private Optional<SourceConflict> detectConflict(String topic, FlagGroup group, Instant now) {
        Set<String> distinctClaims = new LinkedHashSet<>();
        List<String> involvedSources = new ArrayList<>();
        for (KnowledgeFlag flag : group.members()) {
            String suggestion = flag.suggestion();
            if (suggestion != null && !suggestion.isBlank()) {
                distinctClaims.add(suggestion.trim());
            }
            involvedSources.add(flag.id());
        }
        if (distinctClaims.size() < 2) {
            return Optional.empty();
        }
        // 冲突涉及的信源用各标记所引用的信源 —— 此处用标记标识占位，
        // 因为标记本身不是信源；真正的信源在归纳产出的溯源引用里。
        List<String> involved = new ArrayList<>(involvedSources);
        if (involved.size() < 2) {
            return Optional.empty();
        }
        return Optional.of(provenance.recordConflict(topic, involved, now));
    }

    /**
     * 合并各标记的溯源引用。
     *
     * @param group   标记组
     * @param sources 标记标识到权威信源标识的映射
     * @param now     当前时刻
     * @return 合并后的溯源引用
     */
    private List<SourceRef> mergeSourceRefs(FlagGroup group, java.util.Map<String, String> sources,
                                            Instant now) {
        List<SourceRef> refs = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (KnowledgeFlag flag : group.members()) {
            String sourceId = sources.get(flag.id());
            if (sourceId == null || sourceId.isBlank()) {
                continue;
            }
            String key = sourceId + "@" + flag.description();
            if (!seen.add(key)) {
                continue;
            }
            refs.add(provenance.cite(sourceId, flag.description(), now));
        }
        // 已裁决的冲突结论也进溯源 —— 否则「这条知识为什么是这个口径」查不到
        provenance.resolveConflictRef(group.topic()).ifPresent(refs::add);
        return refs;
    }

    /**
     * 构造归纳后的知识正文。
     *
     * @param group 标记组
     * @return 正文文本
     */
    private String buildContent(FlagGroup group) {
        StringBuilder builder = new StringBuilder();
        builder.append("依据权威信源归纳 ").append(group.members().size())
                .append(" 条同主题缺口标记得出的知识：").append(group.topic()).append("。");
        for (KnowledgeFlag flag : group.members()) {
            builder.append("\n- ").append(flag.description());
            if (flag.suggestion() != null && !flag.suggestion().isBlank()) {
                builder.append("；建议：").append(flag.suggestion());
            }
        }
        return builder.toString();
    }

    /**
     * 一组同主题的标记。
     *
     * @param topic   规范化后的主题
     * @param members 组内标记
     */
    public record FlagGroup(String topic, List<KnowledgeFlag> members) {
    }

    /**
     * 归纳结果。
     *
     * @param group     参与的标记组
     * @param status    归纳状态
     * @param title     产出的知识标题
     * @param content   产出的知识正文
     * @param sourceRefs 产出的溯源引用
     * @param flagIds   参与归纳的标记标识
     * @param conflict  检出的冲突，无冲突时为空
     * @param message   结果说明
     */
    public record SynthesisResult(FlagGroup group, SynthesisStatus status, String title,
                                  String content, List<SourceRef> sourceRefs,
                                  List<String> flagIds, SourceConflict conflict, String message) {

        /**
         * 构造成功的归纳结果。
         *
         * @param group      标记组
         * @param title      标题
         * @param content    正文
         * @param sourceRefs 溯源引用
         * @param flagIds    参与标记标识
         * @return 归纳结果
         */
        public static SynthesisResult synthesized(FlagGroup group, String title, String content,
                                                 List<SourceRef> sourceRefs, List<String> flagIds) {
            return new SynthesisResult(group, SynthesisStatus.SYNTHESIZED, title, content,
                    List.copyOf(sourceRefs), List.copyOf(flagIds), null,
                    "已归纳 " + flagIds.size() + " 条同主题标记。");
        }

        /**
         * 构造检出冲突的结果。
         *
         * @param group    标记组
         * @param conflict 冲突记录
         * @return 归纳结果
         */
        public static SynthesisResult conflicted(FlagGroup group, SourceConflict conflict) {
            return new SynthesisResult(group, SynthesisStatus.CONFLICTED, null, null, List.of(),
                    List.of(), conflict,
                    "同主题标记对同一事实给出不同主张，冲突已记录，暂不产出知识条目。");
        }

        /**
         * 构造不适用（无需归纳）的结果。
         *
         * @param message 说明
         * @return 归纳结果
         */
        public static SynthesisResult notApplicable(String message) {
            return new SynthesisResult(null, SynthesisStatus.NOT_APPLICABLE, null, null,
                    List.of(), List.of(), null, message);
        }
    }

    /**
     * 归纳状态。
     */
    public enum SynthesisStatus {

        /** 已归纳出知识产出。 */
        SYNTHESIZED,

        /** 检出冲突，已记录但不产出。 */
        CONFLICTED,

        /** 不适用 —— 无需归纳。 */
        NOT_APPLICABLE
    }
}
