package com.company.bj.agent.memorykb.factory.curator;

import com.company.bj.agent.memorykb.factory.domain.KnowledgeDomain;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * 跨条目归纳的主题分组。
 *
 * <p><b>为什么按主题分组而不是按向量相似度</b>（见阶段三 design.md D2）：
 * 引入向量相似度意味着归纳依赖 embedding 服务 —— 而 embedding 服务不可用时，
 * 归纳就整个不可用。可归纳恰恰是<b>最不该</b>在依赖不可用时失效的能力：
 * 标记已经堆在那里了，正是最需要把它们收敛的时候。
 *
 * <p><b>为什么不用 issueType 分组</b>：{@code MISSING} / {@code ERROR} 描述的是
 * 问题性质（没这条 / 有但不对），不是知识主题。两个标记都是「缺失」，
 * 主题却完全不同 —— 强行合并会产生垃圾知识。
 *
 * <p><b>主题取标记的描述</b>：标记的描述就是「哪里不对」的原文，
 * 它是部署方与业务智能体对同一件事的共同指称。
 */
public final class CurationGrouping {

    private CurationGrouping() {
    }

    /**
     * 规范化主题 —— 折叠连续空白、去除首尾空格。
     *
     * <p>只做空白层面的规范化，<b>不做大小写折叠、不做标点剥离</b> ——
     * 过度规范化会把本该不同的主题合并在一起，那比漏合并更危险。
     *
     * @param topic 原始主题
     * @return 规范化后的主题
     */
    public static String normalize(String topic) {
        if (topic == null) {
            return "";
        }
        String trimmed = topic.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        // 折叠连续空白为一个空格
        StringBuilder builder = new StringBuilder(trimmed.length());
        boolean previousWasSpace = false;
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            boolean isSpace = Character.isWhitespace(ch);
            if (isSpace) {
                if (!previousWasSpace) {
                    builder.append(' ');
                }
                previousWasSpace = true;
            } else {
                builder.append(ch);
                previousWasSpace = false;
            }
        }
        return builder.toString();
    }

    /**
     * 按业务域与主题分组。
     *
     * <p><b>分组键是「业务域 + 主题」而非只是主题</b>：两个不同业务域的
     * 同名主题是两条不同的知识 —— 它们的口径、权威信源、审核标准都不同。
     * 若只按主题分组，两个域的「营收口径」会被合并成一条知识 ——
     * <b>跨域污染</b>。这类污染一旦写入就极难察觉，
     * 因为检索结果「看起来都挺正常」，只是答案偶尔不对。
     *
     * <p><b>空主题按域隔离</b>：主题未知的标记之间不应互相归并，
     * 但同域的它们仍需被处理 —— 所以空主题按「域 + 空主题」成组。
     *
     * @param topics  主题列表
     * @param domains 业务域列表，与主题一一对应
     * @return 分组键到组内元素的映射，保持首次出现的顺序
     */
    public static Map<String, List<Integer>> groupByTopicAndDomain(List<String> topics,
                                                                   List<String> domains) {
        Map<String, List<Integer>> groups = new LinkedHashMap<>();
        for (int i = 0; i < topics.size(); i++) {
            String domain = i < domains.size()
                    ? KnowledgeDomain.normalize(domains.get(i))
                    : KnowledgeDomain.DEFAULT_DOMAIN_ID;
            String key = groupKey(domain, normalize(topics.get(i)));
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(i);
        }
        return groups;
    }

    /**
     * 找出跨业务域的同名主题。
     *
     * <p><b>跨域同名主题必须由人裁决，不能自动合并</b>：两个域对同一主题的
     * 主张可能完全不同 —— 一个域的「营收口径」是到账口径，另一个是签约口径。
     * 自动合并会用一条知识覆盖两个口径，自动裁决则需要跨域的权威性排序规则
     * —— 那是另一个议题，在这里引入等于埋一个「看起来能跑」的坑。
     *
     * <p>因此跨域同名主题被<b>记录为待人工裁决的冲突</b>，不产出条目。
     *
     * @param topics  主题列表
     * @param domains 业务域列表，与主题一一对应
     * @return 跨域同名主题，每项含主题与涉及的域标识
     */
    public static List<CrossDomainTopic> findCrossDomainTopics(List<String> topics,
                                                                List<String> domains) {
        Map<String, List<String>> domainsByTopic = new LinkedHashMap<>();
        for (int i = 0; i < topics.size(); i++) {
            String topic = normalize(topics.get(i));
            String domain = i < domains.size()
                    ? KnowledgeDomain.normalize(domains.get(i))
                    : KnowledgeDomain.DEFAULT_DOMAIN_ID;
            domainsByTopic.computeIfAbsent(topic, k -> new ArrayList<>()).add(domain);
        }

        List<CrossDomainTopic> crossDomain = new ArrayList<>();
        for (var entry : domainsByTopic.entrySet()) {
            List<String> distinct = new ArrayList<>(new LinkedHashSet<>(entry.getValue()));
            if (distinct.size() > 1) {
                crossDomain.add(new CrossDomainTopic(entry.getKey(), distinct));
            }
        }
        return crossDomain;
    }

    /**
     * 跨业务域的同名主题。
     *
     * @param topic    规范化后的主题
     * @param domains 涉及的域标识
     */
    public record CrossDomainTopic(String topic, List<String> domains) {
    }

    /**
     * 构造分组键。
     *
     * <p><b>用长度前缀而非分隔符</b>：域标识与主题都可能含空格、冒号，
     * 用分隔符必然能被伪造出碰撞（域 {@code a} + 主题 {@code b:c}
     * 与 域 {@code a:b} + 主题 {@code c}）。长度前缀让键无歧义。
     *
     * @param domain        规范化的域标识
     * @param normalizedTopic 规范化的主题
     * @return 分组键
     */
    public static String groupKey(String domain, String normalizedTopic) {
        return domain.length() + ":" + domain + normalizedTopic;
    }

    /**
     * 按主题分组。
     *
     * <p>分组键为空的主题单独归入一个组 —— 主题未知的标记之间
     * 不应互相归并，但它们自己仍需被处理。
     *
     * @param topics 主题列表
     * @return 主题到组内元素的映射，保持首次出现的顺序
     */
    public static Map<String, List<Integer>> groupByTopic(List<String> topics) {
        Map<String, List<Integer>> groups = new LinkedHashMap<>();
        for (int i = 0; i < topics.size(); i++) {
            String key = normalize(topics.get(i));
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(i);
        }
        return groups;
    }
}
