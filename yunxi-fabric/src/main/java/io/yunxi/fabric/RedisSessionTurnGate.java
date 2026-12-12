package io.yunxi.fabric;

import io.agentscope.harness.agent.gateway.SessionTurnGate;
import io.agentscope.harness.agent.gateway.TurnBusyException;
import io.agentscope.harness.agent.gateway.TurnLease;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * 基于 Redis 的跨实例 keyed 租约锁（框架 {@link SessionTurnGate} 语义）。以 {@code SET key token NX PX(ttl)}
 * 抢占锁，后台定时续租，关闭时释放租约。
 *
 * <p>续租与释放都必须以「键内仍是本租约的 token」为前提，且判定与写入要在同一段 Lua 内完成：
 * 若在 Java 侧先读后写，两步之间的空窗足以让「原持有者的锁已过期、他人已接管」发生，
 * 结果要么续租夺回他人锁（两个副本同时自认写者），要么删除他人锁。故两条路径都走原子脚本，
 * 条件不满足时静默无操作。</p>
 *
 * <p>抢占在 {@code ACQUIRE_TIMEOUT_MS} 内重试，超时抛 {@link TurnBusyException}，
 * 使并发入站被明确拒绝而非双跑。锁到期（续租失败 / 进程崩溃）由 Redis TTL 自然释放，无需强一致。
 * 当前消费方为 MUSE 技能演进的跨副本单写者互斥；会话轮次串行化由 Durable 执行内核的
 * lease/fencing 承载，本类不再接入会话执行路径。</p>
 *
 * <p>闸门复用全局共享 {@link StringRedisTemplate}（由 Spring Boot 自动配置的全局
 * {@code RedisConnectionFactory} 支撑，绑定 config/redis.yml），不额外创建 Redis 客户端。</p>
 *
 */
public final class RedisSessionTurnGate implements SessionTurnGate {

    /** 日志：续租失败必须可观测——Redis 不可达会让锁到期被他副本接管，静默即并发安全盲区。 */
    private static final Logger log = LoggerFactory.getLogger(RedisSessionTurnGate.class);

    /** 租约 TTL=60 秒：崩溃后由 Redis 自动释放，无需强一致。 */
    private static final long LEASE_TTL_MS = 60_000L;
    /** 续租间隔=20 秒：小于 TTL，保证持有期间租约不过期。 */
    private static final long RENEW_INTERVAL_MS = 20_000L;
    /** 抢锁超时=3 秒：超时抛 TurnBusyException 明确拒绝并发入站，而非双跑。 */
    private static final long ACQUIRE_TIMEOUT_MS = 3_000L;
    /** 抢锁重试间隔=500 毫秒：超时前的重试节奏。 */
    private static final long RETRY_INTERVAL_MS = 500L;

    /** 仅当键内仍是本租约 token 时延长租期（原子 CAS-EXPIRE）。 */
    private static final RedisScript<Long> RENEW_SCRIPT = RedisScript.of(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('pexpire', KEYS[1], ARGV[2]) "
                    + "else return 0 end",
            Long.class);

    /** 仅当键内仍是本租约 token 时删除（原子 compare-and-del）。 */
    private static final RedisScript<Long> RELEASE_SCRIPT = RedisScript.of(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) "
                    + "else return 0 end",
            Long.class);

    /** 全局共享 Redis 模板（复用 Spring 管理的 LettuceConnectionFactory）。 */
    private final StringRedisTemplate redisTemplate;
    /** 锁键前缀：与 "turn:" + 会话键拼成最终 Redis key。 */
    private final String keyPrefix;
    /** 租约时长（默认 60 秒）。 */
    private final Duration leaseTtl;
    /** 续租周期（默认 20 秒）。 */
    private final Duration renewInterval;
    /** 续租失败告警状态：首次失败打 WARN，成功后清零以便下次失败再次告警（避免逐次刷屏）。 */
    private final AtomicBoolean renewWarned = new AtomicBoolean(false);

    /** 单线程守护线程池：为所有活跃租约定时续租。 */
    private final ScheduledExecutorService renewExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "yunxi-turn-gate-renew");
        t.setDaemon(true);
        return t;
    });

    /** 构造跨实例闸门：注入全局共享 Redis 模板与键前缀。 */
    public RedisSessionTurnGate(StringRedisTemplate redisTemplate, String keyPrefix) {
        this(redisTemplate, keyPrefix, Duration.ofMillis(LEASE_TTL_MS), Duration.ofMillis(RENEW_INTERVAL_MS));
    }

    /** 租约时长与续租周期可显式指定，仅供测试压缩时间尺度；生产使用默认常量。 */
    RedisSessionTurnGate(StringRedisTemplate redisTemplate, String keyPrefix, Duration leaseTtl, Duration renewInterval) {
        this.redisTemplate = redisTemplate;
        this.keyPrefix = keyPrefix;
        this.leaseTtl = leaseTtl;
        this.renewInterval = renewInterval;
    }

    /** 把会话键拼为 Redis 锁键 {@code <prefix>turn:<key>}。 */
    private String lockKey(String key) {
        return keyPrefix + "turn:" + key;
    }

    /** 抢占锁：在超时内以 NX+PX 重试，成功后返回带续租的租约；超时抛 {@link TurnBusyException} 拒绝并发入站。 */
    @Override
    public TurnLease acquire(String key) throws InterruptedException, TurnBusyException {
        String lk = lockKey(key);
        String token = UUID.randomUUID().toString();
        long deadline = System.currentTimeMillis() + ACQUIRE_TIMEOUT_MS;
        while (true) {
            Boolean ok = redisTemplate.opsForValue().setIfAbsent(lk, token, leaseTtl);
            if (Boolean.TRUE.equals(ok)) {
                return new RedisTurnLease(lk, token);
            }
            if (System.currentTimeMillis() > deadline) {
                throw new TurnBusyException("turn busy: " + key);
            }
            Thread.sleep(RETRY_INTERVAL_MS);
        }
    }

    /** 判断该会话是否仍持有锁（锁键存在）。 */
    @Override
    public boolean isRunning(String key) {
        return Boolean.TRUE.equals(redisTemplate.hasKey(lockKey(key)));
    }

    /**
     * 执行一次续租（CAS-EXPIRE）：仅当锁键内仍是本 token 才延长 TTL。
     *
     * <p>Redis 不可达时锁会在 TTL 后自然释放、被他副本接管，属并发安全的关键盲区，必须可观测：
     * 首次失败打 WARN（带锁键便于定位），同一轮连续失败不刷屏，恢复成功后清零以便再次告警。</p>
     */
    private void renewOnce(String lockKey, String token) {
        try {
            // 锁已被他副本接管时脚本返回 0、无操作，属预期情形，不计为失败。
            redisTemplate.execute(RENEW_SCRIPT, List.of(lockKey), token, String.valueOf(leaseTtl.toMillis()));
            renewWarned.set(false);
        } catch (RuntimeException e) {
            if (renewWarned.compareAndSet(false, true)) {
                log.warn("[turn-gate] 续租失败，租约将在 TTL 后释放并被他副本接管: key={}", lockKey, e);
            }
        }
    }

    /** 仅供测试直接驱动一次续租（生产路径由后台定时任务调用）。 */
    void renewOnceForTest(String lockKey, String token) {
        renewOnce(lockKey, token);
    }

    /** Redis 租约实现：持有 token，后台定时续租，关闭时原子释放。 */
    private final class RedisTurnLease implements TurnLease {

        /** 锁键（prefix + "turn:" + 会话键）。 */
        private final String lockKey;
        /** 租约 token：续租/释放的身份凭证。 */
        private final String token;
        /** 续租定时任务句柄。 */
        private final ScheduledFuture<?> renewFuture;
        /** 是否已释放：volatile 保证续租线程与关闭线程间可见。 */
        private volatile boolean closed = false;

        /** 创建租约并按 renewInterval 启动定时续租。 */
        RedisTurnLease(String lockKey, String token) {
            this.lockKey = lockKey;
            this.token = token;
            this.renewFuture = renewExecutor.scheduleAtFixedRate(
                    this::renew, renewInterval.toMillis(), renewInterval.toMillis(), TimeUnit.MILLISECONDS);
        }

        /** 定时续租：仅当仍持有本 token 才延长 TTL；失败由 {@link #renewOnce} 打告警。 */
        private void renew() {
            if (closed) {
                return;
            }
            renewOnce(lockKey, token);
        }

        /** 释放租约：取消续租并原子删除锁（仅当仍持有本 token）。 */
        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            renewFuture.cancel(false);
            try {
                // 原子 compare-and-del：仅当仍持有本 token 时删除，避免误删他人锁。
                redisTemplate.execute(RELEASE_SCRIPT, List.of(lockKey), token);
            } catch (RuntimeException ignored) {
                // 释放失败（如 Redis 不可达）：锁到期自动释放，无需强一致。
            }
        }
    }

    /** 仅供测试 / 优雅关闭：停掉续租线程池。 */
    public void shutdown() {
        renewExecutor.shutdownNow();
    }
}
