package io.yunxi.app.resilience;

import io.yunxi.runtime.middleware.ResilienceState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/**
 * 基于 Redis 的集群韧性状态实现：限流计数与熔断状态在集群内共享，是 {@link ResilienceState} 的<strong>唯一</strong>生产实现。
 *
 * <p>与 {@code TenantQuotaMiddleware} 复用平台全局 {@link StringRedisTemplate} 底座，不私建连接工厂。
 *
 * <p><strong>并发与一致性</strong>：三段 Lua 脚本各自原子执行，避免多实例并发下的读改写竞争——
 * <ol>
 *   <li>{@code ACQUIRE_SCRIPT}：固定窗口计数。首次 INCR 设窗口 TTL；超阈值拒绝。key 有 TTL 故不会永久泄漏。</li>
 *   <li>{@code CIRCUIT_CHECK_SCRIPT}：OPEN 未到期拒绝；到期即清除计数进入探测态（近似 HALF-OPEN），
 *       Latch 由下一批成功样本自然关闭。</li>
 *   <li>{@code RECORD_SCRIPT}：成功/失败计数各带 TTL（防泄漏）；样本达阈值且失败率超限则原子置 OPEN。</li>
 * </ol>
 *
 * <p><strong>故障降级</strong>：Redis 不可用或 template 缺失时 fail-open（限流放行、熔断关闭），
 * 保证治理组件故障不拖垮业务调用；降级事件以 WARN 日志记录便于可观测。
 *
 * <p><strong>键空间</strong>：{@code yunxi:resilience:rate:<维度>} 与 {@code yunxi:resilience:cb:<维度>:{state,until,success,failure}}，
 * 与租户配额键空间隔离，互不干扰。
 */
@Component
public class RedisResilienceState implements ResilienceState {

    /** 降级与状态变更日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(RedisResilienceState.class);
    /** 韧性键空间前缀，避免与其他 Redis 用途碰撞。 */
    private static final String KEY_PREFIX = "yunxi:resilience:";

    /**
     * 限流脚本：INCR 计数并返回是否放行。
     * ARGV[1]=窗口秒数，ARGV[2]=窗口上限。首次计数（v==1）时设置窗口 TTL。
     * 返回值 1=放行，0=超限拒绝。
     */
    private static final DefaultRedisScript<Long> ACQUIRE_SCRIPT = new DefaultRedisScript<>(
            "local v = redis.call('incr', KEYS[1])\n"
                    + "if v == 1 then redis.call('expire', KEYS[1], ARGV[1]) end\n"
                    + "if v > tonumber(ARGV[2]) then return 0 else return 1 end",
            Long.class);

    /**
     * 熔断状态查询脚本：ARGV[1]=当前 Unix 秒。
     * 无状态或 OPEN 已到期 → 清计数并返回 1（放行/进入探测态）；OPEN 未到期 → 返回 0（拒绝）。
     */
    private static final DefaultRedisScript<Long> CIRCUIT_CHECK_SCRIPT = new DefaultRedisScript<>(
            "local state = redis.call('get', KEYS[1] .. ':state')\n"
                    + "if not state then return 1 end\n"
                    + "if state == 'OPEN' then\n"
                    + "  local untilSec = tonumber(redis.call('get', KEYS[1] .. ':until') or '0')\n"
                    + "  if untilSec > tonumber(ARGV[1]) then return 0 end\n"
                    + "  redis.call('del', KEYS[1] .. ':success', KEYS[1] .. ':failure',\n"
                    + "              KEYS[1] .. ':state', KEYS[1] .. ':until')\n"
                    + "end\n"
                    + "return 1",
            Long.class);

    /**
     * 结果记录脚本：ARGV[1]=计数后缀(:success/:failure)、ARGV[2]=失败率阈值、
     * ARGV[3]=计数 TTL 秒、ARGV[4]=最小样本数、ARGV[5]=OPEN 到期 Unix 秒。
     * 计数带 TTL 防永久泄漏；达阈值且失败率超限则原子置 OPEN。
     */
    private static final DefaultRedisScript<Long> RECORD_SCRIPT = new DefaultRedisScript<>(
            "redis.call('incr', KEYS[1] .. ARGV[1])\n"
                    + "redis.call('expire', KEYS[1] .. ARGV[1], ARGV[3])\n"
                    + "local ok = tonumber(redis.call('get', KEYS[1] .. ':success') or '0')\n"
                    + "local bad = tonumber(redis.call('get', KEYS[1] .. ':failure') or '0')\n"
                    + "local total = ok + bad\n"
                    + "if total >= tonumber(ARGV[4]) and bad * 100 / total >= tonumber(ARGV[2]) then\n"
                    + "  redis.call('set', KEYS[1] .. ':state', 'OPEN')\n"
                    + "  redis.call('set', KEYS[1] .. ':until', ARGV[5])\n"
                    + "  return 1\n"
                    + "end\n"
                    + "return 0",
            Long.class);

    /** 平台全局 Redis 模板的延迟提供者：缺失时 fail-open，不阻断启动。 */
    private final ObjectProvider<StringRedisTemplate> redisProvider;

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
            Long result = redis.execute(CIRCUIT_CHECK_SCRIPT, List.of(circuitKey(key)),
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
            redis.execute(RECORD_SCRIPT, List.of(circuitKey(key)),
                    success ? ":success" : ":failure",
                    String.valueOf(failureRateThreshold),
                    String.valueOf(Math.max(openSeconds, 60)),
                    String.valueOf(minCalls),
                    String.valueOf(now + openSeconds));
        } catch (RuntimeException e) {
            log.warn("[Resilience] Redis 熔断结果记录失败，fail-open 跳过 key={}: {}", key, e.getMessage());
        }
    }

    /** 限流键：前缀 + rate + 维度。 */
    private static String rateKey(String key) {
        return KEY_PREFIX + "rate:" + key;
    }

    /** 熔断键：前缀 + cb + 维度（其状态字段以 :state/:until/:success/:failure 后缀区分）。 */
    private static String circuitKey(String key) {
        return KEY_PREFIX + "cb:" + key;
    }
}
