package com.company.bj.agent.memorykb.factory;

import static org.assertj.core.api.Assertions.assertThat;

import com.company.bj.agent.memorykb.factory.provenance.SourceAuthority;
import com.company.bj.agent.memorykb.factory.provenance.SourceRef;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 治理层 JSON 序列化辅助的测试。
 */
class GovernanceJsonTest {

    /**
     * 裸 mapper 确实不支持 Instant —— 这是本辅助类存在的理由。
     */
    @Test
    @DisplayName("裸 mapper 确实不支持 Instant")
    void plainMapperCannotSerializeInstant() {
        ObjectMapper plain = new ObjectMapper();
        assertThat(org.assertj.core.api.Assertions.catchThrowable(
                () -> plain.writeValueAsString(Instant.EPOCH)))
                .isInstanceOf(com.fasterxml.jackson.core.JsonProcessingException.class);
    }

    /**
     * 辅助方法能修好一个裸 mapper。
     */
    @Test
    @DisplayName("辅助方法能修好一个裸 mapper")
    void withJavaTimeFixesPlainMapper() throws Exception {
        ObjectMapper plain = new ObjectMapper();

        ObjectMapper fixed = GovernanceJson.withJavaTime(plain);

        assertThat(fixed).isSameAs(plain);
        assertThat(fixed.writeValueAsString(Instant.EPOCH)).isNotBlank();
    }

    /**
     * 重复调用辅助方法是幂等的 —— 不会因重复注册模块而抛异常。
     */
    @Test
    @DisplayName("重复调用辅助方法是幂等的")
    void withJavaTimeIsIdempotent() throws Exception {
        ObjectMapper mapper = new ObjectMapper();

        GovernanceJson.withJavaTime(mapper);
        GovernanceJson.withJavaTime(mapper);

        assertThat(mapper.writeValueAsString(Instant.EPOCH)).isNotBlank();
    }

    /**
     * 溯源引用（含 Instant 字段）可完整往返。
     */
    @Test
    @DisplayName("溯源引用含 Instant 字段可完整往返")
    void sourceRefRoundTrips() throws Exception {
        ObjectMapper mapper = GovernanceJson.withJavaTime(new ObjectMapper());
        List<SourceRef> refs = List.of(
                SourceRef.of("policy-2026", "第 3 章", SourceAuthority.AUTHORITATIVE, Instant.now()));

        String json = mapper.writeValueAsString(refs);
        List<SourceRef> parsed = mapper.readValue(json, new TypeReference<List<SourceRef>>() { });

        assertThat(json).contains("policy-2026");
        assertThat(parsed).hasSize(1);
        assertThat(parsed.get(0).sourceId()).isEqualTo("policy-2026");
        assertThat(parsed.get(0).citedAt()).isNotNull();
    }
}
