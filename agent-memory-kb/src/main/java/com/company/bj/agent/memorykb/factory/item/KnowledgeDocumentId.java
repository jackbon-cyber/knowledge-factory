package com.company.bj.agent.memorykb.factory.item;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * 知识文档标识的派生规则。
 *
 * <p><b>为什么文档标识必须由主题派生，而不是随机生成</b>：
 * 版本治理的前提是「同一主题的知识构成同一条文档的多个版本」。
 * 若每次写入都生成新的随机文档标识，那么：
 * <ul>
 *   <li>同一个主题被策展两次 → 产生两条毫不相干的文档，永远不存在「v2 替代 v1」；</li>
 *   <li>{@code findEffectiveAt} 的窗口函数按 {@code document_id} 分组取在效版本
 *       —— 分组键各不相同，等于没有版本治理。</li>
 * </ul>
 * 换句话说，随机文档标识让「生效条目被替代后转归档」这条规格<b>永远不可能被满足</b>。
 *
 * <p><b>主题即标识</b>：策展以标记的描述为主题（见 {@code CurationGrouping}），
 * 因此「主题的规范化形式」天然是文档的身份。同一主题的多次策展
 * 落到同一 {@code document_id}，版本链随之成立。
 *
 * <p><b>用哈希而非可读原文</b>：主题可能很长且含中文，
 * 直接拼进标识既超长又不便于日志阅读。取 SHA-256 前 16 个十六进制字符 ——
 * 碰撞概率在本应用的数据量级下可忽略。
 */
public final class KnowledgeDocumentId {

    /** 文档标识前缀 —— 与既有约定保持一致。 */
    private static final String PREFIX = "kf-";

    /** 哈希保留的十六进制字符数。 */
    private static final int HASH_LENGTH = 16;

    private KnowledgeDocumentId() {
    }

    /**
     * 按主题派生文档标识。
     *
     * <p>主题的规范化只做空白层面的处理（去首尾空格、折叠连续空白），
     * <b>不做大小写折叠、不做标点剥离</b> —— 与 {@code CurationGrouping.normalize}
     * 的口径完全一致，否则「分组用一种规范化、生成标识用另一种」
     * 会让同组的标记落到不同文档，版本链又断了。
     *
     * @param topic 知识主题
     * @return 派生出的文档标识
     * @throws IllegalArgumentException 主题为空时抛出
     */
    public static String of(String topic) {
        String normalized = normalize(topic);
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("knowledge topic must not be blank");
        }
        return PREFIX + sha256Hex(normalized).substring(0, HASH_LENGTH);
    }

    /**
     * 规范化主题 —— 去首尾空格、折叠连续空白。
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
     * 计算字符串的 SHA-256 十六进制摘要。
     *
     * @param text 待摘要的文本
     * @return 小写十六进制摘要
     */
    private static String sha256Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                builder.append(Character.forDigit((b >> 4) & 0xF, 16));
                builder.append(Character.forDigit(b & 0xF, 16));
            }
            return builder.toString();
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 是 JDK 必备算法，走到这里说明运行环境异常，不该被静默吞掉
            throw new IllegalStateException("当前运行环境不支持 SHA-256", e);
        }
    }
}
