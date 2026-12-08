package com.company.bj.agent.memorykb.factory.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 业务智能体注册表。
 *
 * <p>回答「现在接了哪些智能体、分别属于哪个域」。
 * 这是<b>可查询</b>的注册信息，而不是配置文件里的一个字段 ——
 * 配置里的字段能标注单个智能体的域，但回答不了「接了哪些」。
 *
 * <p><b>未登记回落</b>：查不到的智能体归入缺省域，
 * 上报方标识回落为智能体名。这样单域部署的行为与引入注册表之前完全一致。
 */
public class AgentRegistry {

    private static final Logger log = LoggerFactory.getLogger(AgentRegistry.class);

    /** 按上报方标识索引的注册信息。 */
    private final Map<String, AgentRegistration> registrations = new LinkedHashMap<>();

    /**
     * 登记一个业务智能体。
     *
     * <p>同一上报方标识重复登记时<b>后者覆盖前者</b> ——
     * 重新登记通常是配置变更的结果，覆盖比报错更符合使用者的预期。
     * 但会留下日志，因为「覆盖了谁的域标识」影响治理侧的历史归属判断。
     *
     * @param registration 注册信息
     * @return 登记前的旧注册信息，无则为空
     */
    public Optional<AgentRegistration> register(AgentRegistration registration) {
        if (registration == null) {
            throw new IllegalArgumentException("agent registration must not be null");
        }
        AgentRegistration previous = registrations.put(registration.reporterId(), registration);
        if (previous != null) {
            log.info("上报方 {} 重新登记，业务域由 {} 变更为 {}",
                    registration.reporterId(), previous.domainId(), registration.domainId());
        }
        return Optional.ofNullable(previous);
    }

    /**
     * 按上报方标识查询注册信息。
     *
     * @param reporterId 上报方标识
     * @return 注册信息，未登记时为空
     */
    public Optional<AgentRegistration> findByReporterId(String reporterId) {
        if (reporterId == null || reporterId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(registrations.get(reporterId.trim()));
    }

    /**
     * 取注册信息 —— 未登记时按智能体名回落。
     *
     * @param reporterId 上报方标识
     * @param agentName  智能体名称，用于未登记时的回落
     * @return 注册信息，绝不为空
     */
    public AgentRegistration resolve(String reporterId, String agentName) {
        return findByReporterId(reporterId)
                .orElseGet(() -> AgentRegistration.unregistered(agentName));
    }

    /**
     * 列出全部已登记的业务智能体。
     *
     * @return 注册信息清单，按登记顺序排列
     */
    public List<AgentRegistration> list() {
        return new ArrayList<>(registrations.values());
    }

    /**
     * 列出全部已登记的业务域标识。
     *
     * @return 域标识清单，去重且保持登记顺序
     */
    public List<String> listDomains() {
        return registrations.values().stream()
                .map(AgentRegistration::domainId)
                .distinct()
                .toList();
    }

    /**
     * 已登记的智能体数量。
     *
     * @return 数量
     */
    public int size() {
        return registrations.size();
    }
}
