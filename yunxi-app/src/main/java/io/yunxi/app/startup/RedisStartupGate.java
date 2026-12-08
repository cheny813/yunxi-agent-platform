package io.yunxi.app.startup;

import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 基于 Redis SETNX 的启动闸门。并发启动时仅首个抢到 leader 锁的实例全量布建，
 * 其余实例跳过本地加载；首实例布建完成后释放锁，允许后续实例在需要时自行布建（正确性不受影响）。
 *
 * <p>fail-open：Redis 不可用或协调调用异常时一律放行本实例，避免 Redis 故障阻断启动。</p>
 */
public class RedisStartupGate implements StartupGate {

    /** 日志器：记录 Redis 协调失败与释放失败的告警。 */
    private static final Logger log = LoggerFactory.getLogger(RedisStartupGate.class);

    /** Redis 模板提供者：按需获取，未配置时 fail-open 放行。 */
    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;
    /** 分布式 leader 锁的 Redis key。 */
    private final String lockKey;
    /** 允许的并发 leader 数；小于等于 1 时退化为 SETNX 单 leader。 */
    private final int allowConcurrentLeaders;
    /** leader 锁 TTL：防止实例崩溃后锁永久不释放。 */
    private final Duration ttl;

    /** 基于 Redis 模板提供者、锁键、并发上限与 TTL 构造启动闸门。 */
    public RedisStartupGate(
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            String lockKey,
            int allowConcurrentLeaders,
            Duration ttl) {
        this.redisTemplateProvider = redisTemplateProvider;
        this.lockKey = lockKey;
        this.allowConcurrentLeaders = allowConcurrentLeaders;
        this.ttl = ttl;
    }

    /** 尝试抢 leader 锁：SETNX 成功放行；Redis 不可用或并发 leader>1 时 fail-open 放行。 */
    @Override
    public boolean tryAcquire() {
        StringRedisTemplate redis = redisTemplateProvider.getIfAvailable();
        if (redis == null) {
            // fail-open：Redis 不可用 → 放行本实例（降级为无协调的全量布建）
            return true;
        }
        try {
            if (allowConcurrentLeaders <= 1) {
                Boolean acquired = redis.opsForValue().setIfAbsent(lockKey, UUID.randomUUID().toString(), ttl);
                return acquired != null && acquired;
            }
            // >1 并发 leader：暂退化为放行（多 leader 计数协调后续增强）
            return true;
        } catch (RuntimeException e) {
            log.warn("StartupGate：Redis 协调失败，fail-open 放行本实例", e);
            return true;
        }
    }

    /** 删除 leader 锁；Redis 不可用时跳过，删除失败由 TTL 兜底过期。 */
    @Override
    public void release() {
        StringRedisTemplate redis = redisTemplateProvider.getIfAvailable();
        if (redis == null) {
            return;
        }
        try {
            redis.delete(lockKey);
        } catch (RuntimeException e) {
            log.warn("StartupGate：释放 leader 锁失败（TTL 自动过期）", e);
        }
    }
}
