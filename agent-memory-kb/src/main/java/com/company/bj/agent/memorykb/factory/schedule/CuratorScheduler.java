package com.company.bj.agent.memorykb.factory.schedule;

import com.company.bj.agent.memorykb.factory.approval.ApprovalService;
import com.company.bj.agent.memorykb.factory.curator.CuratorRun;
import com.company.bj.agent.memorykb.factory.curator.CuratorService;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 策展调度器 —— 周期触发策展运行。
 *
 * <p><b>不负责互斥</b>：互斥由 {@link CuratorLockRepository} 提供，
 * 调度器只负责「到点了就试着触发一次」。
 * 两者解耦的意义是：将来换分布式调度组件时，互斥层不动。
 *
 * <p><b>空运行不产生记录</b>（见 design.md D3）：没有待处理标记时，
 * 不写策展运行记录 —— 否则「策展了多少」这个问题会被空运行淹没，
 * 审核积压量与知识库增长量都变得不可读。
 */
public class CuratorScheduler {

    private static final Logger log = LoggerFactory.getLogger(CuratorScheduler.class);

    /** 策展服务。 */
    private final CuratorService curator;

    /** 审核服务 —— 闸门开启时策展产出待审核方案而非直接写入。 */
    private final ApprovalService approvals;

    /** 互斥锁仓储。 */
    private final CuratorLockRepository locks;

    /** 配置。 */
    private final CurationProperties properties;

    /** 本实例的持有者标识 —— 多实例部署时用于区分锁的归属。 */
    private final String holderId;

    /**
     * 构造调度器。
     *
     * @param curator    策展服务
     * @param approvals  审核服务
     * @param locks      互斥锁仓储
     * @param properties 配置
     */
    public CuratorScheduler(CuratorService curator, ApprovalService approvals,
            CuratorLockRepository locks, CurationProperties properties) {
        this(curator, approvals, locks, properties, "instance-" + UUID.randomUUID());
    }

    /**
     * 构造调度器 —— 显式指定持有者标识，便于测试与排查。
     *
     * @param curator    策展服务
     * @param approvals  审核服务
     * @param locks      互斥锁仓储
     * @param properties 配置
     * @param holderId   持有者标识
     */
    public CuratorScheduler(CuratorService curator, ApprovalService approvals,
            CuratorLockRepository locks, CurationProperties properties, String holderId) {
        this.curator = curator;
        this.approvals = approvals;
        this.locks = locks;
        this.properties = properties;
        this.holderId = holderId;
    }

    /**
     * 执行一次调度触发。
     *
     * <p>流程：取互斥锁 → 有待处理标记则策展 → 释放锁。
     * 任何一步失败都不会让调度器停止 —— 下一个周期照常再试。
     *
     * @return 本次触发的结果说明
     */
    public String trigger() {
        if (!properties.schedulerEnabled()) {
            return "策展调度未启用，跳过本次触发。";
        }
        Optional<CuratorLock> lock = locks.tryAcquire(holderId, properties.lockLease());
        if (lock.isEmpty()) {
            // 空触发：另一个实例正在策展。不产生副作用，不写运行记录。
            log.debug("策展互斥锁被占用，本次触发跳过");
            return "策展互斥锁被占用，本次触发跳过。";
        }
        try {
            if (!hasPendingWork()) {
                // 空运行不产生策展运行记录 —— 否则「策展了多少」失去意义
                log.debug("没有待处理的缺口标记，本次触发不产生策展运行");
                return "没有待处理的缺口标记，本次不产生策展运行。";
            }
            var run = curator.curatePending(properties.curatorBatchSize());
            String summary = "策展运行 " + run.id() + " 完成，状态 " + run.status() + "。";
            return summary + runSynthesis(run);
        } catch (RuntimeException e) {
            // 单次失败不导致调度器停止 —— 下一个周期照常再试
            log.warn("策展调度本次触发失败：{}", e.getMessage());
            return "策展调度本次触发失败：" + e.getMessage();
        } finally {
            // 释放锁 —— 即使策展失败也要释放，否则后续策展全被挡住。
            // 锁本身还带过期时间兜底进程崩溃的情况。
            locks.release(holderId);
        }
    }

    /**
     * 在单条策展之后追加跨条目归纳。
     *
     * <p><b>顺序：先单条、后归纳</b>。单条路径「先到先得」——
     * 已被单条处理的标记不再进入归纳，避免同一批标记产出两份重复方案。
     *
     * <p><b>归纳失败不影响单条结果</b>：归纳是增量能力，
     * 它挂了不该让已经成功的单条策展看起来像失败。
     *
     * @param run 单条策展运行记录
     * @return 追加的结果说明
     */
    private String runSynthesis(CuratorRun run) {
        if (!properties.crossItemSynthesisEnabled()) {
            return "";
        }
        try {
            var synthesis = curator.curateSynthesized(properties.curatorBatchSize(),
                    run.flagsProcessed());
            if (!synthesis.enabled()) {
                return "";
            }
            return " 归纳处理 " + synthesis.processedFlagIds().size() + " 条标记，"
                    + "产出 " + synthesis.updatedItemIds().size() + " 条知识，"
                    + "冲突主题 " + synthesis.conflictedTopics().size() + " 个。";
        } catch (RuntimeException e) {
            log.warn("跨条目归纳本次执行失败（单条策展结果不受影响）：{}", e.getMessage());
            return " 跨条目归纳本次执行失败：" + e.getMessage();
        }
    }

    /**
     * 判断当前是否有待处理的缺口标记。
     *
     * <p><b>只看标记，不看待审核方案</b>：待审核的方案说明策展已经跑过了，
     * 知识在等<b>人</b>签字，不等策展。此时再跑一轮策展是空转 ——
     * 而转出来的是同一个标记的重复方案，把审核队列淹没。
     *
     * @return 是否有待处理标记
     */
    private boolean hasPendingWork() {
        return curator.hasPendingFlags();
    }
}
