package io.yunxi.fabric;

import io.agentscope.harness.agent.sandbox.SandboxExecutionGuard;
import io.agentscope.harness.agent.sandbox.SandboxIsolationKey;
import io.agentscope.harness.agent.sandbox.SandboxLease;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

/**
 * 基于全局 Lettuce（StringRedisTemplate）的跨实例沙箱并发计数守卫，语义对齐框架
 * {@code SandboxExecutionGuard} SPI：同一隔离键允许 {@code maxPermits} 个并发持有者。
 *
 * <p>以 Redis Sorted Set 存每个持有者的唯一 token，Lua 脚本原子地判定 {@code ZCARD < maxPermits}
 * 后 ZADD 占位并设置租约 TTL；租约关闭时按 token 精确 ZREM，避免"一个持有者释放时误减他人许可"。
 * 租约 TTL 到期由 Redis 自动淘汰 token，持有者崩溃后许可自然回收，无需强一致。</p>
 *
 * <p>与进程内 {@code Semaphore} 不同，计数状态在 Redis 侧共享，实例数增加不会放大并发上限；
 * 复用全局共享模板，不私建 Redis 客户端。</p>
 */
public class RedisCountingSandboxExecutionGuard implements SandboxExecutionGuard {

    /** 日志：释放失败只 WARN，避免污染调用方清理路径。 */
    private static final Logger log = LoggerFactory.getLogger(RedisCountingSandboxExecutionGuard.class);

    /** 原子获取：ZCARD 未达上限时 ZADD 唯一 token 并置 TTL，返回 1；已满返回 0。 */
    private static final String ACQUIRE_LUA =
            "if redis.call('zcard', KEYS[1]) < tonumber(ARGV[2]) then "
                    + "redis.call('zadd', KEYS[1], ARGV[3], ARGV[1]); "
                    + "redis.call('pexpire', KEYS[1], ARGV[4]); "
                    + "return 1 else return 0 end";

    /** 原子释放：仅移除本持有者 token，键空则删除，返回 1。 */
    private static final String RELEASE_LUA =
            "redis.call('zrem', KEYS[1], ARGV[1]); "
                    + "if redis.call('zcard', KEYS[1]) == 0 then redis.call('del', KEYS[1]) end; "
                    + "return 1";

    /** 获取脚本（返回 Long：1 成功 / 0 已满）。 */
    private static final DefaultRedisScript<Long> ACQUIRE_SCRIPT =
            new DefaultRedisScript<>(ACQUIRE_LUA, Long.class);
    /** 释放脚本（返回 Long：恒 1）。 */
    private static final DefaultRedisScript<Long> RELEASE_SCRIPT =
            new DefaultRedisScript<>(RELEASE_LUA, Long.class);

    /** 全局共享 Redis 模板。 */
    private final StringRedisTemplate redisTemplate;
    /** 计数键前缀，与隔离键十六进制串拼成最终 key。 */
    private final String keyPrefix;
    /** 并发上限（>=1）。 */
    private final int maxPermits;
    /** 租约 TTL（毫秒）。 */
    private final long leaseTtlMillis;
    /** 抢许可失败后的重试间隔（毫秒）。 */
    private final long retryIntervalMillis;

    /** 以给定期限构造计数守卫。 */
    public RedisCountingSandboxExecutionGuard(
            StringRedisTemplate redisTemplate, String keyPrefix, int maxPermits,
            long leaseTtlMillis, long retryIntervalMillis) {
        if (maxPermits < 1) {
            throw new IllegalArgumentException("maxPermits must be >= 1");
        }
        this.redisTemplate = redisTemplate;
        this.keyPrefix = keyPrefix;
        this.maxPermits = maxPermits;
        this.leaseTtlMillis = leaseTtlMillis;
        this.retryIntervalMillis = retryIntervalMillis;
    }

    /** 获取一个并发许可：脚本返回 1 即占位成功，返回 0 则退避重试直至成功（可中断）。 */
    @Override
    public SandboxLease tryEnter(SandboxIsolationKey key) throws InterruptedException {
        String redisKey = keyPrefix + sanitize(key.toString());
        String token = UUID.randomUUID().toString();
        long score = System.currentTimeMillis();
        while (true) {
            Long result = redisTemplate.execute(
                    ACQUIRE_SCRIPT, List.of(redisKey),
                    token, String.valueOf(maxPermits), String.valueOf(score), String.valueOf(leaseTtlMillis));
            if (Long.valueOf(1L).equals(result)) {
                return () -> release(redisKey, token);
            }
            Thread.sleep(retryIntervalMillis);
        }
    }

    /** 释放本持有者 token（Lua 原子），失败仅 WARN，绝不抛出以污染清理链。 */
    private void release(String redisKey, String token) {
        try {
            redisTemplate.execute(RELEASE_SCRIPT, List.of(redisKey), token);
        } catch (Exception e) {
            log.warn("释放沙箱并发许可失败（key={}），已忽略以避免污染调用链清理路径", redisKey, e);
        }
    }

    /** 隔离键转小写十六进制串，避免特殊字符污染 Redis key。 */
    private static String sanitize(String raw) {
        byte[] bytes = raw.getBytes(StandardCharsets.UTF_8);
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}
