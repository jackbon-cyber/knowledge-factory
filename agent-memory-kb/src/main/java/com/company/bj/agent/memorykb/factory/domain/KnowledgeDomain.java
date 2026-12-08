package com.company.bj.agent.memorykb.factory.domain;

/**
 * 业务域标识。
 *
 * <p>业务域是知识库中<b>知识的归属边界</b> —— 「这条知识属于谁」。
 * 多个业务域共用一个知识库时，域标识决定：
 * <ul>
 *   <li>写入时 —— 这条知识归谁；</li>
 *   <li>检索时 —— 谁能看见它；</li>
 *   <li>归纳时 —— 哪些标记可以合并成一条知识。</li>
 * </ul>
 *
 * <p><b>缺省域不是公共域</b>：缺省域是「没标注就是缺省」的兜底落点，
 * 是普通的一个域。若把它当成「没标注就是共享」，
 * 那么任何忘记配置域的接入方，它的知识都会被所有人看到 ——
 * 而那恰恰是最需要防的场景。
 *
 * <p><b>缺省域的标识是稳定的</b>：存量数据的域标识回填到缺省域，
 * 文档标识的重算也要与新写入的保持一致 —— 所以这个字符串不能随意改。
 */
public final class KnowledgeDomain {

    /** 缺省业务域标识。 */
    public static final String DEFAULT_DOMAIN_ID = "default";

    private KnowledgeDomain() {
    }

    /**
     * 规范化业务域标识 —— 空白回落为缺省域。
     *
     * <p>回落而不是抛异常，是因为域标识来自配置与请求头，
     * 缺省是<b>正常</b>的调用形态（单机部署、调试），不是错误。
     *
     * @param domainId 原始域标识
     * @return 规范化后的域标识
     */
    public static String normalize(String domainId) {
        if (domainId == null || domainId.isBlank()) {
            return DEFAULT_DOMAIN_ID;
        }
        return domainId.trim();
    }

    /**
     * 判断是否为缺省业务域。
     *
     * @param domainId 域标识
     * @return 是否为缺省域
     */
    public static boolean isDefault(String domainId) {
        return DEFAULT_DOMAIN_ID.equals(normalize(domainId));
    }
}
