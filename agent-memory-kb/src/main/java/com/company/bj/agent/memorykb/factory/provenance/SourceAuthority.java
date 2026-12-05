package com.company.bj.agent.memorykb.factory.provenance;

/**
 * 原始信源的权威等级。
 *
 * <p>只有权威来源才能作为策展写知识库的<b>直接依据</b>。
 * 非权威来源可以提供线索，但据此写入的知识会变成「另一个模型的猜测」。
 */
public enum SourceAuthority {

    /** 权威来源：正式发布、可追溯的出处。 */
    AUTHORITATIVE,

    /** 非权威来源：个人经验、聊天记录、未经确认的片段。 */
    NON_AUTHORITATIVE;

    /**
     * 解析权威等级取值。
     *
     * @param raw 原始文本
     * @return 对应等级
     * @throws IllegalArgumentException 取值不合法时抛出
     */
    public static SourceAuthority parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("source authority must not be blank");
        }
        for (SourceAuthority authority : values()) {
            if (authority.name().equalsIgnoreCase(raw.trim())) {
                return authority;
            }
        }
        throw new IllegalArgumentException("unsupported source authority: " + raw);
    }
}
