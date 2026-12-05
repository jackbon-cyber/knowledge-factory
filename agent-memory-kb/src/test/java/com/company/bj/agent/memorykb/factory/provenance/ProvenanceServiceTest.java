package com.company.bj.agent.memorykb.factory.provenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 信源权威判定与冲突记录测试。
 */
class ProvenanceServiceTest {

    /** 信源服务。 */
    private final ProvenanceService provenance = new ProvenanceService();

    /**
     * 信源可标记为权威，并作为写入依据。
     */
    @Test
    @DisplayName("信源标记为权威并可作为写入依据")
    void authoritativeSourceIsRecognised() {
        provenance.register("policy-2026", SourceAuthority.AUTHORITATIVE);

        assertThat(provenance.isAuthoritative("policy-2026")).isTrue();
        assertThat(provenance.authorityOf("policy-2026")).isEqualTo(SourceAuthority.AUTHORITATIVE);
    }

    /**
     * 未登记的信源视为非权威 —— 保守默认。
     */
    @Test
    @DisplayName("未登记的信源视为非权威")
    void unregisteredSourceIsNonAuthoritative() {
        assertThat(provenance.isAuthoritative("never-registered")).isFalse();
        assertThat(provenance.authorityOf("never-registered"))
                .isEqualTo(SourceAuthority.NON_AUTHORITATIVE);
    }

    /**
     * 非权威信源被引用时，引用记录里带非权威等级。
     */
    @Test
    @DisplayName("非权威信源被引用时引用记录带非权威等级")
    void nonAuthoritativeSourceIsRecordedAsSuch() {
        provenance.register("wiki-page", SourceAuthority.NON_AUTHORITATIVE);

        SourceRef ref = provenance.cite("wiki-page", "第 3 章", Instant.now());

        assertThat(ref.authority()).isEqualTo(SourceAuthority.NON_AUTHORITATIVE);
    }

    /**
     * 主题可映射到权威信源 —— 策展按标记描述找到信源。
     */
    @Test
    @DisplayName("主题可映射到权威信源")
    void topicMapsToAuthoritativeSource() {
        provenance.registerForTopic("营收口径", "policy-2026", SourceAuthority.AUTHORITATIVE);

        assertThat(provenance.findAuthoritativeSourceFor("营收口径"))
                .contains("policy-2026");
    }

    /**
     * 主题映射到非权威信源时，按权威口径查不到 —— 策展据此拒绝写入。
     */
    @Test
    @DisplayName("主题映射到非权威信源时按权威口径查不到")
    void nonAuthoritativeTopicResolvesToNothing() {
        provenance.registerForTopic("营收口径", "wiki-page", SourceAuthority.NON_AUTHORITATIVE);

        assertThat(provenance.findAuthoritativeSourceFor("营收口径")).isEmpty();
    }

    /**
     * 两个信源给出不同口径时，冲突被显式记录。
     *
     * <p>关键：不静默选取其一 —— 静默取舍会让「引用的是哪条」无从查证，
     * 而那正是错误知识被自我强化的起点。
     */
    @Test
    @DisplayName("两个信源给出不同口径时冲突被显式记录")
    void conflictingSourcesAreRecorded() {
        provenance.recordConflict("营收口径", List.of("policy-2026", "wiki-2025"), Instant.now());

        SourceConflict conflict = provenance.findConflict("营收口径").orElseThrow();

        assertThat(conflict.sourceIds()).containsExactly("policy-2026", "wiki-2025");
        assertThat(conflict.resolved()).isFalse();
    }

    /**
     * 冲突被裁决后留痕 —— 裁决结论可查。
     */
    @Test
    @DisplayName("冲突被裁决后留痕")
    void resolvedConflictKeepsTrace() {
        provenance.recordConflict("营收口径", List.of("a", "b"), Instant.now());

        provenance.resolveConflict("营收口径", "以 policy-2026 为准");

        SourceConflict conflict = provenance.findConflict("营收口径").orElseThrow();
        assertThat(conflict.resolved()).isTrue();
        assertThat(conflict.resolution()).isEqualTo("以 policy-2026 为准");
        // 裁决后仍能看到涉及的信源
        assertThat(conflict.sourceIds()).hasSize(2);
    }

    /**
     * 只有一个信源时无法构成冲突 —— 冲突至少需要两个信源。
     */
    @Test
    @DisplayName("只有一个信源时无法构成冲突")
    void singleSourceIsNotAConflict() {
        assertThatThrownBy(() -> SourceConflict.unresolved("营收口径",
                List.of("only-one"), Instant.now()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("两个信源");
    }

    /**
     * 权威信源清单可枚举 —— 策展的退化路径依赖它。
     */
    @Test
    @DisplayName("权威信源清单可枚举")
    void authoritativeSourceIdsAreEnumerable() {
        provenance.register("policy-2026", SourceAuthority.AUTHORITATIVE);
        provenance.register("wiki-page", SourceAuthority.NON_AUTHORITATIVE);

        assertThat(provenance.authoritativeSourceIds()).containsExactly("policy-2026");
    }
}
