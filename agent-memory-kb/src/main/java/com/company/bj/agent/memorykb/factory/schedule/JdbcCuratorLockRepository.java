package com.company.bj.agent.memorykb.factory.schedule;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import javax.sql.DataSource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 基于关系库行锁的策展互斥锁实现。
 *
 * <p><b>全局单锁</b>：整张表一行，锁标识固定。理由是策展本身单条处理
 * （阶段一 D7 的遗留），一个策展实例本来就不并行处理多条 ——
 * 按标记分锁会让人误以为支持并行。
 *
 * <p><b>获取锁靠条件更新实现原子性</b>，不靠「先查后写」：
 * <pre>
 *   1. 尝试 INSERT 锁行 —— 成功即拿到锁（表为空时的常规路径）
 *   2. 失败说明行已存在 —— 尝试 UPDATE ... WHERE expires_at &lt; now
 *      （接管过期锁，处理进程崩溃留下的僵尸锁）
 *   3. 更新影响行数为 0 —— 锁被别人正常持有，返回空
 * </pre>
 * 「先查后写」在多实例下有竞态窗口：两个实例可能同时查到空，
 * 然后同时写成功 —— 互斥就失效了。条件更新把这个窗口关掉了。
 *
 * <p><b>不标 {@code @Repository}</b>：Bean 由 {@code KnowledgeFactoryConfiguration} 显式装配。
 */
public class JdbcCuratorLockRepository implements CuratorLockRepository {

    /** 表名。 */
    private static final String TABLE = "kb_curator_lock";

    /** 固定锁行标识 —— 全局单锁。 */
    private static final String LOCK_ROW_ID = "curator-global-lock";

    /** 插入锁行。 */
    private static final String INSERT_LOCK = "INSERT INTO " + TABLE
            + " (id, holder, acquired_at, expires_at) VALUES (?, ?, ?, ?)";

    /** 接管过期锁 —— 条件更新的原子性来自这里。 */
    private static final String TAKE_OVER_EXPIRED = "UPDATE " + TABLE
            + " SET holder = ?, acquired_at = ?, expires_at = ?"
            + " WHERE id = ? AND expires_at < ?";

    /** 按持有者释放锁。 */
    private static final String RELEASE_LOCK = "DELETE FROM " + TABLE
            + " WHERE id = ? AND holder = ?";

    /** 查询当前锁。 */
    private static final String SELECT_LOCK = "SELECT * FROM " + TABLE + " WHERE id = ?";

    /** 数据库访问入口。 */
    private final JdbcTemplate jdbc;

    /**
     * 构造仓储实现。
     *
     * @param dataSource 数据源
     */
    public JdbcCuratorLockRepository(DataSource dataSource) {
        this.jdbc = new JdbcTemplate(dataSource);
    }

    @Override
    public Optional<CuratorLock> tryAcquire(String holder, Duration leaseFor) {
        if (holder == null || holder.isBlank()) {
            throw new IllegalArgumentException("锁持有者不能为空");
        }
        if (leaseFor == null || leaseFor.isZero() || leaseFor.isNegative()) {
            throw new IllegalArgumentException("锁租期必须为正");
        }
        Instant now = Instant.now();
        Instant expiresAt = now.plus(leaseFor);

        // 常规路径：表里没有锁行，直接插入即拿到锁
        try {
            jdbc.update(INSERT_LOCK, LOCK_ROW_ID, holder,
                    Timestamp.from(now), Timestamp.from(expiresAt));
            return Optional.of(new CuratorLock(holder, now, expiresAt));
        } catch (DuplicateKeyException e) {
            // 锁行已存在，走接管过期锁的路径
        }

        // 僵尸锁路径：只在锁确实过期时才接管
        int takenOver = jdbc.update(TAKE_OVER_EXPIRED, holder,
                Timestamp.from(now), Timestamp.from(expiresAt), LOCK_ROW_ID, Timestamp.from(now));
        if (takenOver == 0) {
            // 锁被他人正常持有
            return Optional.empty();
        }
        return Optional.of(new CuratorLock(holder, now, expiresAt));
    }

    @Override
    public boolean release(String holder) {
        return jdbc.update(RELEASE_LOCK, LOCK_ROW_ID, holder) > 0;
    }

    @Override
    public Optional<CuratorLock> current() {
        List<CuratorLock> found = jdbc.query(SELECT_LOCK, (rs, rowNum) -> new CuratorLock(
                rs.getString("holder"),
                rs.getTimestamp("acquired_at").toInstant(),
                rs.getTimestamp("expires_at").toInstant()),
                LOCK_ROW_ID);
        return found.isEmpty() ? Optional.empty() : Optional.of(found.get(0));
    }
}
