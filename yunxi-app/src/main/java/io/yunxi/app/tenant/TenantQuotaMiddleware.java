package io.yunxi.app.tenant;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.yunxi.app.config.TenantQuotaProperties;
import io.yunxi.definition.QuotaType;
import io.yunxi.definition.TenantQuota;
import io.yunxi.runtime.tenant.QuotaExceededException;
import io.yunxi.runtime.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * 租户配额中间件（order=100，协议无关横切闸门，挂入 {@code protocolAgnosticMiddlewares} 单一接线点）。
 *
 * <p>职责（单一）：在每次 Agent 调用入口，按当前租户维度强制执行两类配额——
 * ① 每日请求数（固定 24h 窗口，自该租户当日首次请求起算）；② 并发会话数（在途调用数计数）。
 * 任一维度超限即 fail-closed 抛出 {@link QuotaExceededException}（由 {@code TenantQuotaExceptionHandler} 映射 429）。
 *
 * <p>fail-open：未绑定租户（多租户关闭）、未配置配额、或 Redis 不可用时跳过闸门，不阻断既有行为。
 *
 * <p>计数复用平台全局 {@link StringRedisTemplate}（不私建连接）；每日窗口经 Lua 原子 INCR+EXPIRE，
 * 并发信号量经 INCR 进入、Agent 运行结束（任意信号）经 {@code doFinally} DECR——与 Redis 会话轮次闸门同后端，
 * 保证跨实例一致性。
 */
public class TenantQuotaMiddleware implements MiddlewareBase {

    /** 降级与超限日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(TenantQuotaMiddleware.class);

    /**
     * 每日请求数计数脚本：首次 INCR 时设 24h（86400s）TTL 作为固定窗口边界，其后仅累加。
     * 窗口起点是该租户当日首次请求时刻，非自然日零点。
     */
    private static final RedisScript<Long> INCR_DAILY_SCRIPT = RedisScript.of(
            "local v = redis.call('incr', KEYS[1])\nif v == 1 then redis.call('expire', KEYS[1], 86400) end\nreturn v",
            Long.class);
    /**
     * 并发会话数进入脚本：首次 INCR 时设 1h（3600s）TTL 兜底，防止 Agent 异常永不结束时 key 永久泄漏。
     * 正常路径由 DECR_SCRIPT 在调用结束时回退，TTL 仅作异常兜底。
     */
    private static final RedisScript<Long> INCR_CONCURRENT_SCRIPT = RedisScript.of(
            "local v = redis.call('incr', KEYS[1])\nif v == 1 then redis.call('expire', KEYS[1], 3600) end\nreturn v",
            Long.class);
    /**
     * 并发计数回退脚本：DECR 后若 ≤0 则删除 key。
     * 关键修复——若不删除，key 在 Agent 运行超过 1h 后过期，DECR 会创建负数且无 TTL 的 key，
     * 后续 INCR 恒得 ≤0，配额判定永远不触发（永久失效）。抽为常量方法便于单测断言 Lua 语义。
     */
    private static final String DECR_LUA =
            "local v = redis.call('decr', KEYS[1])\nif v <= 0 then redis.call('del', KEYS[1]) end\nreturn v";
    /** 并发回退脚本的 RedisScript 封装。 */
    private static final RedisScript<Long> DECR_SCRIPT = RedisScript.of(DECR_LUA, Long.class);

    /** 供单测读取回退脚本原文（mock RedisTemplate 无法验证 Lua 内部语义）。 */
    static String decrementScript() {
        return DECR_LUA;
    }

    /** 租户配额键空间前缀，与韧性/会话等其他 Redis 用途隔离。 */
    private static final String KEY_PREFIX = "yunxi:tenant-quota:";

    /** 租户配额配置：默认 + 每租户覆盖的合并真相源。 */
    private final TenantQuotaProperties properties;
    /** 平台全局 Redis 模板的延迟提供者：缺失时 fail-open。 */
    private final ObjectProvider<StringRedisTemplate> redisProvider;

    /** 注入配额配置与 Redis 提供者构造中间件。 */
    public TenantQuotaMiddleware(TenantQuotaProperties properties,
            ObjectProvider<StringRedisTemplate> redisProvider) {
        this.properties = properties;
        this.redisProvider = redisProvider;
    }

    /** 只挂 Agent 调用入口扩展点。 */
    @Override
    public Set<MiddlewareBase.ExtensionPoint> activePoints() {
        return EnumSet.of(MiddlewareBase.ExtensionPoint.ON_AGENT);
    }

    /** 洋葱链层级：100，框架按 order 降序排列（外→内）：位于韧性（200）之内、HITL（95）之外。 */
    @Override
    public int order() {
        return 100;
    }

    /**
     * 配额闸门主流程：
     * ① 无租户/无配额 → fail-open 直接放行；
     * ② 每日请求数：INCR 超限即 fail-closed 抛 429（对应异常由 TenantQuotaExceptionHandler 映射）；
     * ③ 并发会话数：INCR 超限立即回退再抛错；未超则在调用结束时经 doFinally（任意信号）DECR 回退。
     */
    @Override
    public Flux<AgentEvent> onAgent(Agent agent, RuntimeContext ctx, AgentInput input,
            Function<AgentInput, Flux<AgentEvent>> next) {
        // ① 未绑定租户（多租户关闭）或无配额配置时，不施加任何限制。
        String tenant = TenantContext.current();
        if (tenant == null) {
            return next.apply(input);
        }
        Optional<TenantQuota> quota = properties.resolve(tenant);
        if (quota.isEmpty()) {
            return next.apply(input);
        }
        TenantQuota q = quota.get();

        if (q.dailyRequestLimit() != null) {
            Long count = safeIncrement(dailyKey(tenant), INCR_DAILY_SCRIPT);
            if (count != null && count > q.dailyRequestLimit()) {
                throw new QuotaExceededException(tenant, QuotaType.DAILY_REQUEST, q.dailyRequestLimit());
            }
        }

        if (q.concurrentSessionLimit() != null) {
            Long current = safeIncrement(concurrentKey(tenant), INCR_CONCURRENT_SCRIPT);
            if (current != null && current > q.concurrentSessionLimit()) {
                safeDecrement(concurrentKey(tenant));
                throw new QuotaExceededException(tenant, QuotaType.CONCURRENT_SESSION, q.concurrentSessionLimit());
            }
            return next.apply(input).doFinally(signal -> safeDecrement(concurrentKey(tenant)));
        }

        return next.apply(input);
    }

    /** 原子计数递增；Redis 缺失/异常时 fail-open 返回 null（调用方据此跳过配额判定）。 */
    private Long safeIncrement(String key, RedisScript<Long> script) {
        try {
            StringRedisTemplate rt = redisProvider.getIfAvailable();
            if (rt == null) {
                return null;
            }
            return rt.execute(script, List.of(key));
        } catch (RuntimeException e) {
            log.warn("[TenantQuota] Redis 计数失败，fail-open 跳过闸门 key={}：{}", key, e.getMessage());
            return null;
        }
    }

    /** 并发计数回退；Redis 缺失/异常时仅 WARN，不影响业务调用结果。 */
    private void safeDecrement(String key) {
        try {
            StringRedisTemplate rt = redisProvider.getIfAvailable();
            if (rt == null) {
                return;
            }
            rt.execute(DECR_SCRIPT, List.of(key));
        } catch (RuntimeException e) {
            log.warn("[TenantQuota] Redis 计数回退失败 key={}：{}", key, e.getMessage());
        }
    }

    /** 每日请求数计数键：租户维度 + daily 后缀。 */
    private static String dailyKey(String tenant) {
        return KEY_PREFIX + tenant + ":daily";
    }

    /** 并发会话数计数键：租户维度 + concurrent 后缀。 */
    private static String concurrentKey(String tenant) {
        return KEY_PREFIX + tenant + ":concurrent";
    }
}
