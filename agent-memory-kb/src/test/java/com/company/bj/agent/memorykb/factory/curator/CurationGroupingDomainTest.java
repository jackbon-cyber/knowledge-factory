package com.company.bj.agent.memorykb.factory.curator;

import static org.assertj.core.api.Assertions.assertThat;

import com.company.bj.agent.memorykb.factory.domain.KnowledgeDomain;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 跨条目归纳的分组规则测试。
 *
 * <p>分组键是「业务域 + 主题」—— 这条规则一旦松了，
 * 跨域污染就会写入知识库，而它的现象是「检索结果看起来都挺正常」。
 */
class CurationGroupingDomainTest {

    /** 主题。 */
    private static final String TOPIC = "营收口径";

    /**
     * 同域同主题归入同一组 —— 版本链与归纳的基本前提。
     */
    @Test
    @DisplayName("同域同主题归入同一组")
    void sameDomainSameTopicSharesGroup() {
        var groups = CurationGrouping.groupByTopicAndDomain(
                List.of(TOPIC, TOPIC), List.of("sales", "sales"));

        assertThat(groups).hasSize(1);
        assertThat(groups.values().iterator().next()).containsExactly(0, 1);
    }

    /**
     * 跨域同主题不入同一组 —— 跨域污染的防线。
     */
    @Test
    @DisplayName("跨域同主题不入同一组")
    void crossDomainSameTopicSplitsGroups() {
        var groups = CurationGrouping.groupByTopicAndDomain(
                List.of(TOPIC, TOPIC), List.of("sales", "finance"));

        assertThat(groups).hasSize(2);
    }

    /**
     * 单域部署下分组结果与只按主题分组时一致 —— 向后兼容。
     */
    @Test
    @DisplayName("单域部署下分组结果与只按主题分组一致")
    void singleDomainMatchesTopicOnlyGrouping() {
        List<String> topics = List.of(TOPIC, TOPIC, "退款口径");
        List<String> domains = List.of("default", "default", "default");

        var domainAware = CurationGrouping.groupByTopicAndDomain(topics, domains);
        var topicOnly = CurationGrouping.groupByTopic(topics);

        assertThat(domainAware).hasSameSizeAs(topicOnly);
        assertThat(domainAware.values().iterator().next()).containsExactly(0, 1);
        assertThat(topicOnly.get(TOPIC)).containsExactly(0, 1);
    }

    /**
     * 空白域标识回落为缺省域。
     */
    @Test
    @DisplayName("空白域标识回落为缺省域")
    void blankDomainFallsBackToDefault() {
        // List.of 不接受 null，所以用空白串代表「没传域」
        var groups = CurationGrouping.groupByTopicAndDomain(
                List.of(TOPIC, TOPIC), List.of("  ", "   "));

        assertThat(groups).hasSize(1);
    }

    /**
     * 分组键不可被伪造 —— 域与主题的分隔必须无歧义。
     */
    @Test
    @DisplayName("分组键不可被伪造")
    void groupKeyCannotBeForged() {
        var groups = CurationGrouping.groupByTopicAndDomain(
                List.of("b:c", "c"), List.of("a", "a:b"));

        assertThat(groups).hasSize(2);
    }

    /**
     * 跨域同名主题被检出 —— 供人工裁决。
     */
    @Test
    @DisplayName("跨域同名主题被检出")
    void crossDomainTopicIsDetected() {
        var crossDomain = CurationGrouping.findCrossDomainTopics(
                List.of(TOPIC, TOPIC, "退款口径"),
                List.of("sales", "finance", "sales"));

        assertThat(crossDomain).hasSize(1);
        assertThat(crossDomain.get(0).topic()).isEqualTo(TOPIC);
        assertThat(crossDomain.get(0).domains()).containsExactly("sales", "finance");
    }

    /**
     * 同域同名主题不算跨域冲突。
     */
    @Test
    @DisplayName("同域同名主题不算跨域冲突")
    void sameDomainTopicIsNotCrossDomain() {
        var crossDomain = CurationGrouping.findCrossDomainTopics(
                List.of(TOPIC, TOPIC), List.of("sales", "sales"));

        assertThat(crossDomain).isEmpty();
    }

    /**
     * 缺省域与显式缺省域视为同一域。
     */
    @Test
    @DisplayName("缺省域与显式缺省域视为同一域")
    void defaultDomainIsNotCrossDomain() {
        var crossDomain = CurationGrouping.findCrossDomainTopics(
                List.of(TOPIC, TOPIC),
                List.of(KnowledgeDomain.DEFAULT_DOMAIN_ID, "default"));

        assertThat(crossDomain).isEmpty();
    }
}
