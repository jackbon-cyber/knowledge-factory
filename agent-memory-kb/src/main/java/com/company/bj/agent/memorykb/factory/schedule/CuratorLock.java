package com.company.bj.agent.memorykb.factory.schedule;

import java.time.Instant;

/**
 * 策展互斥锁的持有信息。
 *
 * <p>锁行带<b>过期时间</b>：进程崩溃时不会留下永久锁 ——
 * 后续策展可接管过期锁。这比「靠 finally 释放」的兜底更可靠：
 * 进程被 kill -9 时 finally 根本不会执行。
 *
 * @param holder     持有者标识
 * @param acquiredAt 获取时间
 * @param expiresAt  过期时间
 */
public record CuratorLock(String holder, Instant acquiredAt, Instant expiresAt) {

    /**
     * 判断该锁在给定时刻是否已过期。
     *
     * @param now 当前时刻
     * @return 是否已过期
     */
    public boolean isExpired(Instant now) {
        return now.isAfter(expiresAt);
    }
}
