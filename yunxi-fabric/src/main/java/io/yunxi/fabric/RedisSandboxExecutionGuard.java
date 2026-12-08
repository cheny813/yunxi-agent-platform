package io.yunxi.fabric;

import io.agentscope.harness.agent.sandbox.SandboxExecutionGuard;
import io.agentscope.harness.agent.sandbox.SandboxIsolationKey;
import io.agentscope.harness.agent.sandbox.SandboxLease;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

/**
 * 基于全局 Lettuce（StringRedisTemplate）的跨实例沙箱执行守卫，语义对齐框架 RedisSandboxExecutionGuard
 * （SET NX + 租约 TTL + Lua 原子释放）。
 *
 * <p>框架 extensions-redis 的 Redis 守卫使用 Jedis(UnifiedJedis)，与 yunxi 全局 Redis 基础设施
 * （Lettuce）无法对接；在 yunxi 产品平面提供 Lettuce 适配，复用框架 SandboxExecutionGuard
 * 接口语义，不碰框架源码、不私建 Redis 客户端。</p>
 */
public class RedisSandboxExecutionGuard implements SandboxExecutionGuard {

    /** 平台全局 Lettuce Redis 模板（复用统一连接工厂，不私建客户端）。 */
    private final StringRedisTemplate redisTemplate;
    /** 沙箱锁键前缀，与隔离键的十六进制串拼接成最终 Redis key。 */
    private final String keyPrefix;
    /** 租约 TTL（毫秒）：持有者崩溃后锁自动过期，避免死锁。 */
    private final long leaseTtlMillis;
    /** 抢锁失败后的重试间隔（毫秒）。 */
    private final long retryIntervalMillis;
    /** 释放失败告警的日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(RedisSandboxExecutionGuard.class);

    /** 原子释放脚本：仅当 value 等于持有者 token 时才删除键，避免误删他人租约。 */
    private static final String RELEASE_LUA =
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end";

    /** 以默认 60 秒租约、100 毫秒重试间隔构造。 */
    public RedisSandboxExecutionGuard(StringRedisTemplate redisTemplate, String keyPrefix) {
        this(redisTemplate, keyPrefix, 60_000L, 100L);
    }

    /** 注入 Redis 模板、键前缀、租约 TTL 与重试间隔。 */
    public RedisSandboxExecutionGuard(
            StringRedisTemplate redisTemplate, String keyPrefix, long leaseTtlMillis, long retryIntervalMillis) {
        this.redisTemplate = redisTemplate;
        this.keyPrefix = keyPrefix;
        this.leaseTtlMillis = leaseTtlMillis;
        this.retryIntervalMillis = retryIntervalMillis;
    }

    /** SET NX + TTL 抢锁，失败按 retryIntervalMillis 重试直至成功（可中断）；返回租约，close 时原子释放。 */
    @Override
    public SandboxLease tryEnter(SandboxIsolationKey key) throws InterruptedException {
        String redisKey = keyPrefix + sanitize(key.toString());
        String token = UUID.randomUUID().toString();
        while (true) {
            Boolean acquired =
                    redisTemplate.opsForValue().setIfAbsent(redisKey, token, Duration.ofMillis(leaseTtlMillis));
            if (Boolean.TRUE.equals(acquired)) {
                return () -> release(redisKey, token);
            }
            Thread.sleep(retryIntervalMillis);
        }
    }

    /** 以 Lua 原子释放锁（token 匹配才删）；失败仅 WARN 不抛，避免污染调用方清理路径。 */
    private void release(String redisKey, String token) {
        try {
            DefaultRedisScript<Long> script = new DefaultRedisScript<>(RELEASE_LUA, Long.class);
            redisTemplate.execute(script, List.of(redisKey), token);
        } catch (Exception e) {
            // 对齐框架契约：释放失败必须记录并吞掉，绝不抛出，避免污染 harness 沙箱释放后的清理路径。
            log.warn("释放沙箱执行锁失败（key={}），已忽略以避免污染调用链清理路径", redisKey, e);
        }
    }

    /** 把隔离键转为小写十六进制串，避免特殊字符污染 Redis key。 */
    private static String sanitize(String raw) {
        byte[] bytes = raw.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}
