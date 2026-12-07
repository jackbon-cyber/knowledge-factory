package com.company.bj.agent.memorykb.factory.version;

import java.time.Duration;

/**
 * 阶段三的知识版本治理配置。
 *
 * <p><b>默认值刻意保守</b>：单信源退化路径关闭、跨条目归纳关闭、老化清理关闭。
 * 三个开关都是「打开后行为会变」的那种 —— 归纳会把多条标记合并成一条知识，
 * 退化路径会让主题匹配失效被掩盖，老化清理会让待处理队列突然少一批。
 * 任何一个都不该在部署时默认生效。
 *
 * @param allowSingleSourceFallback 是否允许「只有一个权威信源时直接采用」的退化路径
 * @param flagAgingDays              老化标记清理阈值（天），0 表示不启用
 * @param crossItemSynthesis         是否启用跨条目归纳
 */
public record VersionGovernanceProperties(boolean allowSingleSourceFallback,
                                          int flagAgingDays,
                                          boolean crossItemSynthesis) {

    /**
     * 构造默认配置 —— 全部关闭。
     *
     * @return 默认配置
     */
    public static VersionGovernanceProperties defaults() {
        return new VersionGovernanceProperties(false, 0, false);
    }

    /**
     * 老化清理阈值对应的时长。
     *
     * @return 阈值时长，未启用时为零
     */
    public Duration flagAgingWindow() {
        return flagAgingDays <= 0 ? Duration.ZERO : Duration.ofDays(flagAgingDays);
    }

    /**
     * 老化清理是否启用。
     *
     * @return 是否启用
     */
    public boolean flagAgingEnabled() {
        return flagAgingDays > 0;
    }
}
