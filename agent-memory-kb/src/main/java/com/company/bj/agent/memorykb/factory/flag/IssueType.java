package com.company.bj.agent.memorykb.factory.flag;

/**
 * 缺口标记的问题类型。
 *
 * <p>区分「缺失」与「错误」是策展分流的前提 —— 缺失是「没这条」，
 * 通常要新建条目；错误是「有但不对」，通常是改现有条目。
 * 不区分的话，策展面对一条标记无从下手：建新的还是改旧的？
 */
public enum IssueType {

    /** 知识缺失：需要该知识但知识库里没有。 */
    MISSING,

    /** 知识错误：知识库里有，但与事实不符。 */
    WRONG;

    /**
     * 解析上报方给出的取值。
     *
     * <p>上报方是看到问题的人，由他声明最快；服务端只校验取值合法性，
     * 防止脏数据进库。
     *
     * @param raw 上报方给出的原始文本
     * @return 对应的问题类型
     * @throws IllegalArgumentException 取值不合法时抛出
     */
    public static IssueType parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("issue_type must not be blank");
        }
        String normalized = raw.trim();
        for (IssueType type : values()) {
            if (type.name().equalsIgnoreCase(normalized)) {
                return type;
            }
        }
        // 中文取值也接受 —— 上报方可能是模型，措辞不一定用枚举名
        if ("缺失".equals(normalized) || "missing".equalsIgnoreCase(normalized)) {
            return MISSING;
        }
        if ("错误".equals(normalized) || "wrong".equalsIgnoreCase(normalized)) {
            return WRONG;
        }
        throw new IllegalArgumentException(
            "unsupported issue_type: " + raw + ", expected one of MISSING / WRONG");
    }
}
