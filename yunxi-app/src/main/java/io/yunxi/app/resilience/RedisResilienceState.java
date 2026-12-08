package io.yunxi.app.resilience;

import io.yunxi.runtime.middleware.ResilienceState;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * 集群韧性状态：限流窗口计数与熔断状态机全部落 Redis，跨实例共享单一真相源。
 *
 * <p><strong>Redis Cluster 兼容</strong>：所有 Lua 脚本显式声明全部 KEYS（不靠 {@code KEYS[1] .. 后缀} 动态派生），
 * 且同一状态机关联的 key 共享 hash tag {@code {维度}}，保证落在同一 slot——Cluster 下不会出现 CROSSSLOT。
 * 状态字段以独立 key 表达（{@code :state/:until/:success/:failure}），hash tag 让它们同槽。</p>
 *
 * <p><strong>键空间</strong>：{@code yunxi:resilience:rate:{维度}} 与
 * {@code yunxi:resilience:cb:{维度}:{state,until,success,failure}}，与租户配额键空间隔离。</p>
 */
@Component
public class RedisResilienceState implements ResilienceState {

    /** 降级与状态变更日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(RedisResilienceState.class);
    /** 韧性键空间前缀，避免与其他 Redis 用途碰撞。 */
    private static final String KEY_PREFIX = "yunxi:resilience:";

    /**
     * 限流脚本：INCR 计数并返回是否放行。
     * KEYS[1]=计数键；ARGV[1]=窗口秒数，ARGV[2]=窗口上限。首次计数（v==1）时设置窗口 TTL。
     * 返回值 1=放行，0=超限拒绝。
     */
    private static final DefaultRedisScript<Long> ACQUIRE_SCRIPT = new DefaultRedisScript<>(
            "local v = redis.call('incr', KEYS[1])\n"
                    + "if v == 1 then redis.call('expire', KEYS[1], ARGV[1]) end\n"
                    + "if v > tonumber(ARGV[2]) then return 0 else return 1 end",
            Long.class);

    /**
     * 熔断状态查询脚本：显式 4 KEYS，ARGV[1]=当前 Unix 秒。
     * KEYS[1]=success，KEYS[2]=failure，KEYS[3]=state，KEYS[4]=until（与 RECORD_SCRIPT 完全相同顺序）。
     * 无状态或 OPEN 已到期 → 清计数并返回 1（放行/进入探测态）；OPEN 未到期 → 返回 0（拒绝）。
     */
    private static final DefaultRedisScript<Long> CIRCUIT_CHECK_SCRIPT = new DefaultRedisScript<>(
            "local state = redis.call('get', KEYS[3])\n"
                    + "if not state then return 1 end\n"
                    + "if state == 'OPEN' then\n"
                    + "  local untilSec = tonumber(redis.call('get', KEYS[4]) or '0')\n"
                    + "  if untilSec > tonumber(ARGV[1]) then return 0 end\n"
                    + "  redis.call('del', KEYS[1], KEYS[2], KEYS[3], KEYS[4])\n"
                    + "end\n"
                    + "return 1",
            Long.class);

    /**
     * 结果记录脚本：显式 4 KEYS，ARGV[1]=成功计数键后缀索引(1)/失败(0)、ARGV[2]=失败率阈值、
     * ARGV[3]=计数 TTL 秒、ARGV[4]=最小样本数、ARGV[5]=OPEN 到期 Unix 秒。
     * KEYS[1]=success，KEYS[2]=failure，KEYS[3]=state，KEYS[4]=until。
     * 计数带 TTL 防永久泄漏；达阈值且失败率超限则原子置 OPEN。
     */
    private static final DefaultRedisScript<Long> RECORD_SCRIPT = new DefaultRedisScript<>(
            "local counter = KEYS[1]\n"
                    + "if tonumber(ARGV[1]) == 0 then counter = KEYS[2] end\n"
                    + "redis.call('incr', counter)\n"
                    + "redis.call('expire', counter, ARGV[3])\n"
                    + "local ok = tonumber(redis.call('get', KEYS[1]) or '0')\n"
                    + "local bad = tonumber(redis.call('get', KEYS[2]) or '0')\n"
                    + "local total = ok + bad\n"
                    + "if total >= tonumber(ARGV[4]) and bad * 100 / total >= tonumber(ARGV[2]) then\n"
                    + "  redis.call('set', KEYS[3], 'OPEN')\n"
                    + "  redis.call('set', KEYS[4], ARGV[5])\n"
                    + "  return 1\n"
                    + "end\n"
                    + "return 0",
            Long.class);

    /** 平台全局 Redis 模板的延迟提供者：缺失时 fail-open，不阻断启动。 */
    private final ObjectProvider<StringRedisTemplate> redisProvider;

    /** 注入 Redis 模板提供者构造集群韧性状态（缺失时 fail-open）。 */
    public RedisResilienceState(ObjectProvider<StringRedisTemplate> redisProvider) {
        this.redisProvider = redisProvider;
    }

    /** 集群限流：委托 Redis 原子计数；后端不可用或异常时 fail-open 放行。 */
    @Override
    public boolean acquirePermission(String key, int limit, int windowSeconds) {
        StringRedisTemplate redis = redisProvider.getIfAvailable();
        if (redis == null) {
            return true;
        }
        try {
            Long result = redis.execute(ACQUIRE_SCRIPT, List.of(rateKey(key)),
                    String.valueOf(windowSeconds), String.valueOf(limit));
            return result == null || result == 1L;
        } catch (RuntimeException e) {
            log.warn("[Resilience] Redis 限流失败，fail-open 放行 key={}: {}", key, e.getMessage());
            return true;
        }
    }

    /** 集群熔断查询：OPEN 未到期则拒绝；后端异常时 fail-open 关闭熔断。 */
    @Override
    public boolean isCircuitOpen(String key) {
        StringRedisTemplate redis = redisProvider.getIfAvailable();
        if (redis == null) {
            return false;
        }
        try {
            Long result = redis.execute(CIRCUIT_CHECK_SCRIPT, circuitKeys(key),
                    String.valueOf(Instant.now().getEpochSecond()));
            return result != null && result == 0L;
        } catch (RuntimeException e) {
            log.warn("[Resilience] Redis 熔断状态读取失败，fail-open 关闭熔断 key={}: {}", key, e.getMessage());
            return false;
        }
    }

    /** 结果回写：成功/失败计数原子递增并驱动熔断状态机；后端异常时 fail-open 跳过。 */
    @Override
    public void recordOutcome(String key, boolean success, int failureRateThreshold, int minCalls, int openSeconds) {
        StringRedisTemplate redis = redisProvider.getIfAvailable();
        if (redis == null) {
            return;
        }
        try {
            long now = Instant.now().getEpochSecond();
            redis.execute(RECORD_SCRIPT, circuitKeys(key),
                    success ? "1" : "0",
                    String.valueOf(failureRateThreshold),
                    String.valueOf(Math.max(openSeconds, 60)),
                    String.valueOf(minCalls),
                    String.valueOf(now + openSeconds));
        } catch (RuntimeException e) {
            log.warn("[Resilience] Redis 熔断结果记录失败，fail-open 跳过 key={}: {}", key, e.getMessage());
        }
    }

    /** 限流键：前缀 + rate + 带 hash tag 的维度（Cluster 单键无需同槽，tag 保持命名一致）。 */
    private static String rateKey(String key) {
        return KEY_PREFIX + "rate:{" + key + "}";
    }

    /**
     * 熔断状态机的 4 个 key，共享 hash tag {@code {维度}} 保证 Cluster 同槽。
     * 顺序与 CIRCUIT_CHECK_SCRIPT / RECORD_SCRIPT 的 KEYS 索引严格一致：success / failure / state / until。
     */
    private static List<String> circuitKeys(String key) {
        String base = KEY_PREFIX + "cb:{" + key + "}";
        return List.of(
                base + ":success",
                base + ":failure",
                base + ":state",
                base + ":until");
    }
}
