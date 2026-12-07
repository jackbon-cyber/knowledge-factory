package com.company.bj.agent.memorykb.factory.curator;

import static org.assertj.core.api.Assertions.assertThat;

import com.company.bj.agent.memorykb.factory.flag.IssueType;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlag;
import com.company.bj.agent.memorykb.factory.provenance.ProvenanceService;
import com.company.bj.agent.memorykb.factory.provenance.SourceAuthority;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 跨条目归纳的测试。
 *
 * <p><b>重点验证「冲突只记录不裁决」</b> —— 这是阶段三最关键的纪律：
 * 同主题标记给出不同主张时，系统记录冲突但<b>不产出知识条目</b>，
 * 裁决交由阶段二的审核闸门。
 */
class CurationSynthesisServiceTest {

    /** 归纳服务。 */
    private CurationSynthesisService synthesis;

    /** 信源服务。 */
    private ProvenanceService provenance;

    /**
     * 每个用例前重建服务。
     */
    @BeforeEach
    void setUp() {
        provenance = new ProvenanceService();
        synthesis = new CurationSynthesisService(provenance);
    }

    /**
     * 构造一条标记。
     *
     * @param id          标记标识
     * @param description 描述（主题）
     * @param suggestion  建议，可为空
     * @return 标记
     */
    private KnowledgeFlag flag(String id, String description, String suggestion) {
        return KnowledgeFlag.pending(id, "business-agent", null, IssueType.MISSING,
                description, suggestion, Instant.parse("2026-12-01T00:00:00Z"));
    }

    /**
     * 同主题的两条标记被归为一组。
     */
    @Test
    @DisplayName("同主题标记被归入同一组")
    void sameTopicFlagsAreGroupedTogether() {
        List<KnowledgeFlag> flags = List.of(
                flag("f1", "营收口径", "补充正确口径"),
                flag("f2", "营收口径", null),
                flag("f3", "退款口径", "补充退款口径"));

        List<CurationSynthesisService.FlagGroup> groups = synthesis.groupByTopic(flags);

        assertThat(groups).hasSize(2);
        assertThat(groups.stream().filter(g -> g.members().size() == 2).count()).isEqualTo(1);
    }

    /**
     * 主题规范化折叠空白差异 —— 「营收 口径」与「营收 口径」视为同一主题。
     */
    @Test
    @DisplayName("主题规范化折叠连续空白")
    void normalizationCollapsesWhitespace() {
        assertThat(CurationGrouping.normalize("  营收   口径  ")).isEqualTo("营收 口径");
        assertThat(CurationGrouping.normalize("营收\t口径")).isEqualTo("营收 口径");
        assertThat(CurationGrouping.normalize(null)).isEmpty();
    }

    /**
     * 归纳成功 —— 产出携带参与标记标识与合并后的溯源引用。
     */
    @Test
    @DisplayName("归纳成功时产出携带参与标记标识与溯源引用")
    void synthesisProducesItemWithFlagsAndRefs() {
        provenance.registerForTopic("营收口径", "policy-2026", SourceAuthority.AUTHORITATIVE);
        List<KnowledgeFlag> flags = List.of(
                flag("f1", "营收口径", null),
                flag("f2", "营收口径", null));
        Map<String, String> sources = Map.of("f1", "policy-2026", "f2", "policy-2026");

        CurationSynthesisService.FlagGroup group =
                synthesis.groupByTopic(flags).get(0);
        CurationSynthesisService.SynthesisResult result =
                synthesis.synthesize(group, sources, Instant.now());

        assertThat(result.status()).isEqualTo(CurationSynthesisService.SynthesisStatus.SYNTHESIZED);
        assertThat(result.flagIds()).containsExactlyInAnyOrder("f1", "f2");
        assertThat(result.sourceRefs()).isNotEmpty();
        assertThat(result.title()).isEqualTo("营收口径");
    }

    /**
     * 主张冲突时记录冲突但不产出条目 —— 只记录不裁决。
     */
    @Test
    @DisplayName("主张冲突时记录冲突但不产出条目")
    void conflictingClaimsAreRecordedButNotSynthesized() {
        provenance.registerForTopic("营收口径", "policy-2026", SourceAuthority.AUTHORITATIVE);
        List<KnowledgeFlag> flags = List.of(
                flag("f1", "营收口径", "按到账口径统计"),
                flag("f2", "营收口径", "按签约口径统计"));
        Map<String, String> sources = Map.of("f1", "policy-2026", "f2", "policy-2026");

        CurationSynthesisService.FlagGroup group = synthesis.groupByTopic(flags).get(0);
        CurationSynthesisService.SynthesisResult result =
                synthesis.synthesize(group, sources, Instant.now());

        assertThat(result.status())
                .isEqualTo(CurationSynthesisService.SynthesisStatus.CONFLICTED);
        assertThat(result.title()).isNull();
        assertThat(result.conflict()).isNotNull();
        assertThat(result.conflict().resolved()).isFalse();
        // 冲突必须留痕
        assertThat(provenance.findConflict("营收口径")).isPresent();
    }

    /**
     * 单条标记不触发归纳。
     */
    @Test
    @DisplayName("单条标记不触发归纳")
    void singleFlagDoesNotTriggerSynthesis() {
        provenance.registerForTopic("营收口径", "policy-2026", SourceAuthority.AUTHORITATIVE);
        List<KnowledgeFlag> flags = List.of(flag("f1", "营收口径", null));

        CurationSynthesisService.FlagGroup group = synthesis.groupByTopic(flags).get(0);
        CurationSynthesisService.SynthesisResult result =
                synthesis.synthesize(group, Map.of("f1", "policy-2026"), Instant.now());

        assertThat(result.status())
                .isEqualTo(CurationSynthesisService.SynthesisStatus.NOT_APPLICABLE);
    }

    /**
     * 缺信源的标记不参与溯源合并 —— 无溯源不产出。
     */
    @Test
    @DisplayName("无可用溯源时不产出知识")
    void noAuthoritativeSourceYieldsNoSynthesis() {
        List<KnowledgeFlag> flags = List.of(
                flag("f1", "营收口径", null),
                flag("f2", "营收口径", null));

        CurationSynthesisService.FlagGroup group = synthesis.groupByTopic(flags).get(0);
        CurationSynthesisService.SynthesisResult result =
                synthesis.synthesize(group, Map.of(), Instant.now());

        assertThat(result.status())
                .isEqualTo(CurationSynthesisService.SynthesisStatus.NOT_APPLICABLE);
        assertThat(result.sourceRefs()).isEmpty();
    }
}
