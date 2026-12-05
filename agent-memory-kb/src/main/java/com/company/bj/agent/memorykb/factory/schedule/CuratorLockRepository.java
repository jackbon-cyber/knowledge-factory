package com.company.bj.agent.memorykb.factory.schedule;

import java.time.Duration;
import java.util.Optional;

/**
 * 策展互斥锁端口。
 *
 * <p><b>为什么是关系库而不是内存锁</b>（见 design.md D2）：
 * 调度必然被部署到多实例。内存锁（{@code synchronized} / {@code ReentrantLock}）
 * 在多实例间<b>互不可见</b> —— 用它做互斥等于没有互斥。
 * 关系库是唯一已经被所有实例共享的状态。
 */
public interface CuratorLockRepository {

    /**
     * 尝试获取锁。
     *
     * <p>获取失败时返回空，<b>不抛异常</b> —— 「拿不到锁」是正常的并发结果，
     * 不是错误。
     *
     * @param holder   持有者标识
     * @param leaseFor 锁的租期时长，到期后可被接管
     * @return 获取成功返回锁信息，被占用返回空
     */
    Optional<CuratorLock> tryAcquire(String holder, Duration leaseFor);

    /**
     * 释放锁。仅当锁属于给定持有者时才释放 ——
     * 否则一个进程会误释放另一个进程刚接管到的锁。
     *
     * @param holder 持有者标识
     * @return 是否释放成功
     */
    boolean release(String holder);

    /**
     * 查询当前锁。
     *
     * @return 当前锁，无锁时为空
     */
    Optional<CuratorLock> current();
}
