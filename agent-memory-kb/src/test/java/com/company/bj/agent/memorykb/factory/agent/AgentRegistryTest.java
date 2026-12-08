package com.company.bj.agent.memorykb.factory.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.company.bj.agent.memorykb.factory.domain.KnowledgeDomain;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 智能体注册表测试。
 *
 * <p>注册表回答「这条缺口是谁报的」——
 * 若两个接入方共用同一个上报方标识，治理侧将完全无法区分它们。
 */
class AgentRegistryTest {

    /** 注册表。 */
    private final AgentRegistry registry = new AgentRegistry();

    /**
     * 登记后可按上报方标识查回。
     */
    @Test
    @DisplayName("登记后可按上报方标识查回")
    void registeredAgentCanBeFound() {
        registry.register(new AgentRegistration("reporter-a", "sales", "销售助手"));

        AgentRegistration found = registry.findByReporterId("reporter-a").orElseThrow();

        assertThat(found.domainId()).isEqualTo("sales");
        assertThat(found.agentName()).isEqualTo("销售助手");
    }

    /**
     * 未登记时回落为缺省域，且上报方标识为智能体名。
     */
    @Test
    @DisplayName("未登记的智能体回落为缺省域")
    void unregisteredAgentFallsBackToDefaultDomain() {
        AgentRegistration resolved = registry.resolve("unknown", "临时助手");

        assertThat(resolved.domainId()).isEqualTo(KnowledgeDomain.DEFAULT_DOMAIN_ID);
        assertThat(resolved.reporterId()).isEqualTo("临时助手");
    }

    /**
     * 两个同名但不同上报方的智能体互不混淆。
     */
    @Test
    @DisplayName("同名不同上报方的智能体互不混淆")
    void sameNameDifferentReportersDoNotCollide() {
        registry.register(new AgentRegistration("reporter-a", "sales", "助手"));
        registry.register(new AgentRegistration("reporter-b", "finance", "助手"));

        assertThat(registry.findByReporterId("reporter-a").orElseThrow().domainId())
                .isEqualTo("sales");
        assertThat(registry.findByReporterId("reporter-b").orElseThrow().domainId())
                .isEqualTo("finance");
        assertThat(registry.size()).isEqualTo(2);
    }

    /**
     * 重新登记覆盖旧信息 —— 配置变更是正常操作路径。
     */
    @Test
    @DisplayName("重新登记覆盖旧信息")
    void reRegistrationOverridesPrevious() {
        registry.register(new AgentRegistration("reporter-a", "sales", "助手"));
        AgentRegistration previous = registry.register(
                new AgentRegistration("reporter-a", "finance", "助手")).orElseThrow();

        assertThat(previous.domainId()).isEqualTo("sales");
        assertThat(registry.findByReporterId("reporter-a").orElseThrow().domainId())
                .isEqualTo("finance");
        assertThat(registry.size()).isEqualTo(1);
    }

    /**
     * 域清单去重。
     */
    @Test
    @DisplayName("域清单去重且保持登记顺序")
    void domainListIsDeduplicated() {
        registry.register(new AgentRegistration("reporter-a", "sales", "助手"));
        registry.register(new AgentRegistration("reporter-b", "sales", "助手"));
        registry.register(new AgentRegistration("reporter-c", "finance", "助手"));

        assertThat(registry.listDomains()).containsExactly("sales", "finance");
    }

    /**
     * 空白上报方标识被拒绝 —— 空标识会让所有接入方共用同一个。
     */
    @Test
    @DisplayName("空白上报方标识被拒绝")
    void blankReporterIdIsRejected() {
        assertThatThrownBy(() -> new AgentRegistration("  ", "sales", "助手"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /**
     * 空白域标识回落为缺省域。
     */
    @Test
    @DisplayName("空白域标识回落为缺省域")
    void blankDomainFallsBackToDefault() {
        AgentRegistration registration = new AgentRegistration("reporter-a", "  ", "助手");

        assertThat(registration.domainId()).isEqualTo(KnowledgeDomain.DEFAULT_DOMAIN_ID);
    }
}
