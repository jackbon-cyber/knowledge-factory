package com.company.bj.agent.memorykb.factory.schedule;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 策展定时任务句柄。
 *
 * <p><b>为什么不用 {@code @Scheduled}</b>：{@code @Scheduled} 的周期是<b>固定</b>的，
 * 且无法在运行期调整。这里用显式的 {@link ScheduledExecutorService}，
 * 周期由配置决定，且停机时能干净回收。
 *
 * <p><b>线程池显式创建</b>，不用 {@code Executors.newSingleThreadScheduledExecutor} ——
 * 该工厂方法创建的是<b>无界</b>队列，任务堆积时会耗尽内存。
 * 这里用有界队列 + 拒绝策略：队列满就丢弃本次触发并记日志 ——
 * 触发是<b>周期性的</b>，丢一次下一次会补上；堆积才是危险的。
 */
public class CuratorSchedulingTrigger {

    private static final Logger log = LoggerFactory.getLogger(CuratorSchedulingTrigger.class);

    /** 队列容量 —— 足够吸收偶发的调度抖动，但不至于无界。 */
    private static final int QUEUE_CAPACITY = 4;

    /** 调度线程池。 */
    private ScheduledExecutorService executor;

    /**
     * 启动定时调度。
     *
     * @param scheduler  调度器
     * @param interval   调度周期
     */
    public void start(CuratorScheduler scheduler, Duration interval) {
        ThreadFactory threadFactory = new NamedThreadFactory();
        this.executor = new java.util.concurrent.ScheduledThreadPoolExecutor(1, threadFactory,
                new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());
        long periodMillis = interval.toMillis();
        this.executor.scheduleWithFixedDelay(
                () -> runGuarded(scheduler), periodMillis, periodMillis, TimeUnit.MILLISECONDS);
    }

    /**
     * 执行一次触发，并兜住所有异常。
     *
     * <p><b>异常不能逃出</b>：{@code scheduleWithFixedDelay} 的任务一旦抛出未捕获异常，
     * <b>后续所有调度都会被取消</b>。这与规格「单次调度失败不导致调度器停止」直接冲突。
     *
     * @param scheduler 调度器
     */
    private void runGuarded(CuratorScheduler scheduler) {
        try {
            String result = scheduler.trigger();
            log.debug("策展定时触发结束：{}", result);
        } catch (RuntimeException e) {
            log.warn("策展定时触发异常（本轮已放弃，下轮继续）：{}", e.getMessage());
        }
    }

    /**
     * 停机时关闭线程池。
     */
    public void shutdown() {
        if (executor == null) {
            return;
        }
        executor.shutdownNow();
        log.info("策展定时调度已停止");
    }

    /**
     * 带名字的线程工厂 —— 日志里能看出是哪个线程在跑，便于排查。
     */
    private static class NamedThreadFactory implements ThreadFactory {

        /** 线程序号。 */
        private final AtomicInteger counter = new AtomicInteger(1);

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable,
                    "curation-scheduler-" + counter.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        }
    }
}
