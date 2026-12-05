package com.company.bj.agent.memorykb.factory.schedule;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Optional;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

/**
 * 策展互斥锁测试。
 *
 * <p>重点验证<b>多实例语义</b> —— 锁在共享存储上，
 * 两个"实例"用两个仓储对象访问同一个库，行为与一个实例一致。
 */
class JdbcCuratorLockRepositoryTest {

    /** 第一个"实例"的锁仓储。 */
    private CuratorLockRepository instanceA;

    /** 第二个"实例"的锁仓储。 */
    private CuratorLockRepository instanceB;

    /**
     * 每个用例前重建干净的表。
     */
    @BeforeEach
    void setUp() {
        DataSource dataSource = new SimpleDriverDataSource(new org.h2.Driver(),
            "jdbc:h2:mem:lock;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP TABLE IF EXISTS kb_curator_lock");
        jdbc.execute("""
            CREATE TABLE kb_curator_lock (
                id VARCHAR(36) PRIMARY KEY, holder VARCHAR(128) NOT NULL,
                acquired_at TIMESTAMP NOT NULL, expires_at TIMESTAMP NOT NULL)""");

        // 两个仓储对象共享同一个数据源 —— 模拟两个应用实例
        instanceA = new JdbcCuratorLockRepository(dataSource);
        instanceB = new JdbcCuratorLockRepository(dataSource);
    }

    /**
     * 首个持有者能拿到锁。
     */
    @Test
    @DisplayName("首个持有者能拿到锁")
    void firstHolderAcquiresLock() {
        Optional<CuratorLock> lock = instanceA.tryAcquire("instance-a", Duration.ofMinutes(5));

        assertThat(lock).isPresent();
        assertThat(lock.get().holder()).isEqualTo("instance-a");
    }

    /**
     * 已有未过期锁时，第二个实例拿不到 —— 这就是多实例互斥。
     */
    @Test
    @DisplayName("已有未过期锁时第二个实例拿不到")
    void secondInstanceCannotAcquireActiveLock() {
        instanceA.tryAcquire("instance-a", Duration.ofMinutes(5));

        assertThat(instanceB.tryAcquire("instance-b", Duration.ofMinutes(5))).isEmpty();
    }

    /**
     * 释放后可以再次获取。
     */
    @Test
    @DisplayName("释放后可以再次获取")
    void lockCanBeAcquiredAfterRelease() {
        instanceA.tryAcquire("instance-a", Duration.ofMinutes(5));

        assertThat(instanceA.release("instance-a")).isTrue();

        assertThat(instanceB.tryAcquire("instance-b", Duration.ofMinutes(5))).isPresent();
    }

    /**
     * 释放别人的锁是无效的 —— 否则一个进程会误释放另一个进程刚接管到的锁。
     */
    @Test
    @DisplayName("释放别人的锁无效")
    void cannotReleaseAnotherHolderLock() {
        instanceA.tryAcquire("instance-a", Duration.ofMinutes(5));

        assertThat(instanceB.release("instance-b")).isFalse();
        // 锁仍在原持有者手里
        assertThat(instanceA.current()).get()
                .extracting(CuratorLock::holder).isEqualTo("instance-a");
    }

    /**
     * 锁已过期时可被接管 —— 处理进程崩溃留下的僵尸锁。
     */
    @Test
    @DisplayName("锁已过期时可被接管")
    void expiredLockCanBeTakenOver() {
        // 用极短租期模拟「上一个进程崩溃后锁未释放」
        instanceA.tryAcquire("instance-a", Duration.ofMillis(1));

        // 等锁自然过期
        try {
            Thread.sleep(50);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        assertThat(instanceB.tryAcquire("instance-b", Duration.ofMinutes(5))).isPresent();
        assertThat(instanceB.current()).get()
                .extracting(CuratorLock::holder).isEqualTo("instance-b");
    }

    /**
     * 未持锁时查询当前锁返回空。
     */
    @Test
    @DisplayName("未持锁时查询当前锁返回空")
    void currentLockIsEmptyWhenUnlocked() {
        assertThat(instanceA.current()).isEmpty();
    }

    /**
     * 非法租期被拒绝 —— 零租期会让锁立刻失效，互斥形同虚设。
     */
    @Test
    @DisplayName("非法租期被拒绝")
    void invalidLeaseIsRejected() {
        assertThat(org.assertj.core.api.Assertions.catchThrowable(
                () -> instanceA.tryAcquire("instance-a", Duration.ZERO)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(org.assertj.core.api.Assertions.catchThrowable(
                () -> instanceA.tryAcquire("", Duration.ofMinutes(1))))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
