package com.company.bj.agent.memorykb.factory.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.company.bj.agent.memorykb.factory.domain.KnowledgeDomain;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 文档标识派生规则测试。
 *
 * <p>标识是版本链的地基 —— 派生规则一旦错了，
 * 「v2 替代 v1」就永远不会发生，而且现象是「检索结果看起来都挺正常」。
 */
class KnowledgeDocumentIdTest {

    /** 主题。 */
    private static final String TOPIC = "营收口径按到账口径统计";

    /**
     * 同主题派生同一标识 —— 版本链成立的前提。
     */
    @Test
    @DisplayName("同主题派生同一文档标识")
    void sameTopicYieldsSameDocumentId() {
        assertThat(KnowledgeDocumentId.of(TOPIC))
                .isEqualTo(KnowledgeDocumentId.of(TOPIC));
    }

    /**
     * 空白差异不影响标识 —— 规范化口径必须与分组口径一致。
     */
    @Test
    @DisplayName("空白差异不影响派生结果")
    void whitespaceDoesNotChangeDocumentId() {
        assertThat(KnowledgeDocumentId.of(TOPIC))
                .isEqualTo(KnowledgeDocumentId.of("  " + TOPIC + "  "));
    }

    /**
     * 缺省域下与只按主题派生时一致 —— 存量数据无需重算。
     */
    @Test
    @DisplayName("缺省域下与只按主题派生的结果一致")
    void defaultDomainMatchesTopicOnlyDerivation() {
        assertThat(KnowledgeDocumentId.of(KnowledgeDomain.DEFAULT_DOMAIN_ID, TOPIC))
                .isEqualTo(KnowledgeDocumentId.of(TOPIC));
    }

    /**
     * 缺省域与显式传入的缺省域一致 —— 传不传、传什么都要收敛到同一结果。
     */
    @Test
    @DisplayName("空白域标识回落为缺省域")
    void blankDomainFallsBackToDefault() {
        assertThat(KnowledgeDocumentId.of("  ", TOPIC))
                .isEqualTo(KnowledgeDocumentId.of(TOPIC));
    }

    /**
     * 跨域同名主题产生不同标识 —— 版本链不能跨域污染。
     */
    @Test
    @DisplayName("跨域同名主题产生不同的文档标识")
    void crossDomainSameTopicYieldsDifferentDocumentId() {
        String domainA = KnowledgeDocumentId.of("sales", TOPIC);
        String domainB = KnowledgeDocumentId.of("finance", TOPIC);

        assertThat(domainA).isNotEqualTo(domainB);
    }

    /**
     * 同域同主题仍然产生同一标识 —— 版本链在域内正常成立。
     */
    @Test
    @DisplayName("同域同主题仍产生相同的文档标识")
    void sameDomainSameTopicYieldsSameDocumentId() {
        assertThat(KnowledgeDocumentId.of("sales", TOPIC))
                .isEqualTo(KnowledgeDocumentId.of("sales", TOPIC));
    }

    /**
     * 域与主题的分隔不可被伪造 —— 否则能人为制造标识碰撞。
     */
    @Test
    @DisplayName("域与主题的分隔不可被伪造")
    void domainTopicBoundaryCannotBeForged() {
        // 域 "a" + 主题 "b:c" 与 域 "a:b" + 主题 "c" 必须是两条不同的文档
        String first = KnowledgeDocumentId.of("a", "b:c");
        String second = KnowledgeDocumentId.of("a:b", "c");

        assertThat(first).isNotEqualTo(second);
    }

    /**
     * 空主题被拒绝 —— 空标识会让所有空主题条目落到同一条文档上。
     */
    @Test
    @DisplayName("空主题被拒绝")
    void blankTopicIsRejected() {
        assertThatThrownBy(() -> KnowledgeDocumentId.of("  "))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
