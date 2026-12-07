package com.company.bj.agent.memorykb.factory.curator;

import java.util.ArrayList;
import java.util.LinkedHashMap;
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
