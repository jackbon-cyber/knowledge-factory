package com.company.bj.agent.memorykb.factory.schedule;

import java.time.Duration;

/**
 * 策展调度与审核闸门的配置。
 *
 * <p><b>默认值刻意保守</b>：调度默认关闭、闸门默认开启。
 * 上线时不要突然开始自动写知识库 —— 默认配置下系统行为与阶段一一致
 * （不调度，但手动策展需经审核）。
 *
 * @param schedulerEnabled     定时调度是否启用
 * @param scheduleInterval     调度周期间隔
 * @param curatorBatchSize     单次策展运行最多处理的标记数
 * @param lockLease            互斥锁租期 —— 需大于单次策展的最长耗时
 * @param approvalGateEnabled  审核闸门是否开启
 * @param crossItemSynthesisEnabled 跨条目归纳是否启用
 */
public record CurationProperties(
    boolean schedulerEnabled,
    Duration scheduleInterval,
    int curatorBatchSize,
    Duration lockLease,
    boolean approvalGateEnabled,
    boolean crossItemSynthesisEnabled) {

    /** 默认单次处理的标记数。 */
    public static final int DEFAULT_BATCH_SIZE = 10;

    /** 默认锁租期 —— 十分钟。 */
    public static final Duration DEFAULT_LOCK_LEASE = Duration.ofMinutes(10);

    /** 默认调度周期 —— 一小时。 */
    public static final Duration DEFAULT_INTERVAL = Duration.ofHours(1);

    /**
     * 构造默认配置：调度关闭、闸门开启、归纳关闭。
     */
    public CurationProperties() {
        this(false, DEFAULT_INTERVAL, DEFAULT_BATCH_SIZE, DEFAULT_LOCK_LEASE, true, false);
    }

    /**
     * 构造配置 —— 归纳关闭。
     *
     * <p>保留这个重载是为了不破坏既有调用方（单元测试与装配代码）。
     *
     * @param schedulerEnabled    定时调度是否启用
     * @param scheduleInterval    调度周期间隔
     * @param curatorBatchSize    单次策展运行最多处理的标记数
     * @param lockLease           互斥锁租期
     * @param approvalGateEnabled 审核闸门是否开启
     */
    public CurationProperties(boolean schedulerEnabled, Duration scheduleInterval,
            int curatorBatchSize, Duration lockLease, boolean approvalGateEnabled) {
        this(schedulerEnabled, scheduleInterval, curatorBatchSize, lockLease,
                approvalGateEnabled, false);
    }

    /**
     * 规范化并校验字段。
     */
    public CurationProperties {
        if (scheduleInterval == null || scheduleInterval.isZero()
                || scheduleInterval.isNegative()) {
            throw new IllegalArgumentException("调度周期必须为正");
        }
        if (lockLease == null || lockLease.isZero() || lockLease.isNegative()) {
            throw new IllegalArgumentException("锁租期必须为正");
        }
        if (curatorBatchSize <= 0) {
            throw new IllegalArgumentException("单次处理标记数必须为正");
        }
    }
}
