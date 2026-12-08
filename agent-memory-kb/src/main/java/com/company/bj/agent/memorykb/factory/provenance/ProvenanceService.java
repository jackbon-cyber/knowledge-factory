package com.company.bj.agent.memorykb.factory.provenance;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 信源权威判定与溯源服务。
 *
 * <p><b>为什么权威等级是运行时注册而不是持久化</b>：阶段一的信源权威性
 * 由部署方在启动时声明（配置或注册调用），不随业务数据变化。
 * 把它做成数据库表会多出一张需要治理的表，而它的变更频率近乎为零。
 *
 * <p><b>为什么冲突要显式记录</b>：多个信源对同一事实给出不同版本时，
 * 静默选取其一就丢掉了「引用的是哪条」的线索 ——
 * 而这正是错误知识被自我强化的起点。
 */
public class ProvenanceService {

    /** 信源权威等级注册表。 */
    private final Map<String, SourceAuthority> authorities = new ConcurrentHashMap<>();

    /** 主题到信源的映射，策展按主题找信源。 */
    private final Map<String, String> topicSources = new ConcurrentHashMap<>();

    /** 已记录的冲突，按主题索引。 */
    private final Map<String, SourceConflict> conflicts = new ConcurrentHashMap<>();

    /** 跨业务域的同名主题冲突，单独存放以免与同域主张冲突互相覆盖。 */
    private final Map<String, SourceConflict> crossDomainConflicts = new ConcurrentHashMap<>();

    /**
     * 登记信源的权威等级。
     *
     * @param sourceId  信源标识
     * @param authority 权威等级
     */
    public void register(String sourceId, SourceAuthority authority) {
        if (sourceId == null || sourceId.isBlank()) {
            throw new IllegalArgumentException("source id must not be blank");
        }
        authorities.put(sourceId, authority);
    }

    /**
     * 判断信源是否权威。
     *
     * <p><b>未登记的信源视为非权威</b> —— 保守默认：
     * 宁可少写一条知识，也不要把来路不明的结论写进库。
     *
     * @param sourceId 信源标识
     * @return 是否权威
     */
    public boolean isAuthoritative(String sourceId) {
        if (sourceId == null) {
            return false;
        }
        return authorities.get(sourceId) == SourceAuthority.AUTHORITATIVE;
    }

    /**
     * 取信源的权威等级。
     *
     * @param sourceId 信源标识
     * @return 权威等级，未登记时为非权威
     */
    public SourceAuthority authorityOf(String sourceId) {
        return authorities.getOrDefault(sourceId, SourceAuthority.NON_AUTHORITATIVE);
    }

    /**
     * 构造一条溯源引用。
     *
     * @param sourceId  信源标识
     * @param location  信源位置
     * @param citedAt  引用时间
     * @return 溯源引用，权威等级由注册表决定
     */
    public SourceRef cite(String sourceId, String location, java.time.Instant citedAt) {
        return SourceRef.of(sourceId, location, authorityOf(sourceId), citedAt);
    }

    /**
     * 记录一次信源冲突。
     *
     * @param topic     冲突主题
     * @param sourceIds 涉及的信源标识
     * @param now       记录时间
     * @return 冲突记录
     */
    public SourceConflict recordConflict(String topic, List<String> sourceIds, java.time.Instant now) {
        SourceConflict conflict = SourceConflict.unresolved(topic, sourceIds, now);
        conflicts.put(topic, conflict);
        return conflict;
    }

    /**
     * 记录一次跨业务域的同名主题冲突。
     *
     * <p><b>为什么单独一个方法而不是复用 {@link #recordConflict}</b>：
     * 跨域冲突的「涉及方」是<b>业务域</b>而不是信源。两者混在一个键空间里，
     * 会出现「同域的主张冲突」与「跨域的主题冲突」互相覆盖 ——
     * 后记录的会顶掉先记录的，冲突信息丢失。
     *
     * <p>因此跨域冲突用<b>带域前缀的键</b>单独存放。
     * 前缀里带长度是为了避免与普通主题键碰撞
     * （普通主题理论上可以长得像前缀）。
     *
     * @param topic   规范化后的主题
     * @param domains 涉及的业务域标识
     * @param now     记录时间
     * @return 冲突记录
     */
    public SourceConflict recordCrossDomainConflict(String topic, List<String> domains,
                                                    java.time.Instant now) {
        String key = crossDomainKey(topic);
        List<String> involved = domains == null ? List.of() : List.copyOf(domains);
        SourceConflict conflict = SourceConflict.unresolved(topic, involved, now);
        crossDomainConflicts.put(key, conflict);
        return conflict;
    }

    /**
     * 查某主题的跨业务域冲突记录。
     *
     * @param topic 主题
     * @return 冲突记录，不存在时为空
     */
    public Optional<SourceConflict> findCrossDomainConflict(String topic) {
        return Optional.ofNullable(crossDomainConflicts.get(crossDomainKey(topic)));
    }

    /**
     * 列出全部跨业务域的冲突记录。
     *
     * @return 冲突记录列表
     */
    public List<SourceConflict> crossDomainConflicts() {
        return new ArrayList<>(crossDomainConflicts.values());
    }

    /**
     * 构造跨域冲突的存储键。
     *
     * @param topic 主题
     * @return 存储键
     */
    private static String crossDomainKey(String topic) {
        String normalized = topic == null ? "" : topic;
        return "cross-domain:" + normalized.length() + ":" + normalized;
    }

    /**
     * 查某主题的冲突记录。
     *
     * @param topic 冲突主题
     * @return 冲突记录，不存在时为空
     */
    public Optional<SourceConflict> findConflict(String topic) {
        return Optional.ofNullable(conflicts.get(topic));
    }

    /**
     * 登记信源与主题的对应关系，并给出权威等级。
     *
     * <p>主题到信源的映射是策展找信源的依据：标记的描述就是主题，
     * 策展按主题找到对应的信源，再判断它是否权威。
     *
     * @param topic     主题
     * @param sourceId  信源标识
     * @param authority 权威等级
     */
    public void registerForTopic(String topic, String sourceId, SourceAuthority authority) {
        if (topic == null || topic.isBlank()) {
            throw new IllegalArgumentException("topic must not be blank");
        }
        register(sourceId, authority);
        topicSources.put(topic, sourceId);
    }

    /**
     * 找出某主题对应的权威信源。
     *
     * @param topic 主题
     * @return 权威信源标识，该主题无信源或信源非权威时为空
     */
    public Optional<String> findAuthoritativeSourceFor(String topic) {
        if (topic == null || topic.isBlank()) {
            return Optional.empty();
        }
        String sourceId = topicSources.get(topic);
        if (sourceId == null) {
            return Optional.empty();
        }
        return isAuthoritative(sourceId) ? Optional.of(sourceId) : Optional.empty();
    }

    /**
     * 列出全部权威信源标识。
     *
     * @return 权威信源标识列表
     */
    public List<String> authoritativeSourceIds() {
        return authorities.entrySet().stream()
                .filter(entry -> entry.getValue() == SourceAuthority.AUTHORITATIVE)
                .map(java.util.Map.Entry::getKey)
                .sorted()
                .toList();
    }

    /**
     * 裁决某主题的冲突。
     *
     * @param topic      冲突主题
     * @param resolution 裁决结论
     * @return 裁决后的冲突记录
     */
    public Optional<SourceConflict> resolveConflict(String topic, String resolution) {
        SourceConflict existing = conflicts.get(topic);
        if (existing == null) {
            return Optional.empty();
        }
        SourceConflict resolved = existing.resolvedWith(resolution);
        conflicts.put(topic, resolved);
        return Optional.of(resolved);
    }

    /**
     * 取某主题已裁决冲突的结论，作为一条可写入条目溯源的引用。
     *
     * <p><b>裁决结论要能进溯源</b> —— 否则「这条知识为什么是这个口径」就查不到。
     * 冲突记录本身保留，但结论要能被后续产出复用。
     *
     * @param topic 主题
     * @return 裁决结论的溯源引用，未裁决或无冲突时为空
     */
    public Optional<SourceRef> resolveConflictRef(String topic) {
        SourceConflict existing = conflicts.get(topic);
        if (existing == null || !existing.resolved() || existing.resolution() == null) {
            return Optional.empty();
        }
        return Optional.of(SourceRef.of(existing.topic(),
                "冲突裁决结论：" + existing.resolution(),
                SourceAuthority.AUTHORITATIVE, existing.recordedAt()));
    }

    /**
     * 列出全部已登记主题的信源映射。
     *
     * <p><b>部署检查用</b> —— 主题到信源的映射配全了没有，
     * 看一眼这个映射的规模与内容就知道。
     *
     * @return 主题到信源标识的映射
     */
    public Map<String, String> topicSourceRegistrations() {
        return Map.copyOf(topicSources);
    }
}
