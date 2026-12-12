package io.yunxi.app.tenant;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ModelCallEndEvent;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.QuotaType;
import io.yunxi.definition.TenantQuota;
import io.yunxi.definition.TenantQuotaConfig;
import io.yunxi.definition.UserQuotaConfig;
import io.yunxi.runtime.tenant.InvocationContext;
import io.yunxi.runtime.tenant.QuotaExceededException;
import io.yunxi.runtime.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import reactor.core.publisher.Flux;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * 租户配额中间件（order=100，协议无关横切闸门，挂入 {@code protocolAgnosticMiddlewares} 单一接线点）。
 *
 * <p>职责（单一）：在每次 Agent 调用入口，按租户与用户两个维度强制执行配额——
 * ① 每日请求数（固定 24h 窗口）；② 并发会话数（在途调用数计数）；③ 每日 token（模型调用
 * input+output 累计，{@code ModelCallEndEvent.getUsage()} 的 provider 报告口径）。
 * 租户维度作用于整租户；用户维度（{@link UserQuotaConfig}）作用于租户内单个用户，
 * 防止部分用户过度占用租户总量。任一维度超限即 fail-closed 抛出 {@link QuotaExceededException}
 * （由 {@code TenantQuotaExceptionHandler} 映射 429）。
 *
 * <p>配额覆盖的唯一权威存储是 {@link ConfigCenter}（Web 管理端写入，PostgreSQL 持久化 +
 * 跨实例失效广播）；未配置即不限额（fail-open）。token 计量仅在对应限额已配置时进行，
 * 写入复用平台全局 {@link StringRedisTemplate}（跨实例一致）；每日窗口经 Lua 原子 INCRBY+EXPIRE。
 *
 * <p>软限额边界：入口判定依据的是已累计用量，当次调用自身的 token 消耗要到模型调用结束才计入，
 * 实际用量可能超出限值一次调用的幅度——与每日请求数「先计数后判定」的精度同级。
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
    /**
     * token 计量脚本：INCRBY 本次模型调用增量（ARGV[1]）；键无 TTL（新键或已过期）时补 24h 固定窗口。
     */
    private static final RedisScript<Long> INCRBY_TOKENS_SCRIPT = RedisScript.of(
            "local v = redis.call('incrby', KEYS[1], ARGV[1])\n"
                    + "if redis.call('ttl', KEYS[1]) < 0 then redis.call('expire', KEYS[1], 86400) end\nreturn v",
            Long.class);

    /** 供单测读取回退脚本原文（mock RedisTemplate 无法验证 Lua 内部语义）。 */
    static String decrementScript() {
        return DECR_LUA;
    }

    /** 租户配额键空间前缀，与韧性/会话等其他 Redis 用途隔离。 */
    private static final String KEY_PREFIX = "yunxi:tenant-quota:";

    /** 配额覆盖唯一权威存储（ConfigCenter 内存镜像，热路径零 DB IO）。 */
    private final ConfigCenter configCenter;
    /** 平台全局 Redis 模板的延迟提供者：缺失时 fail-open。 */
    private final ObjectProvider<StringRedisTemplate> redisProvider;

    /** 注入配置中心与 Redis 提供者构造中间件。 */
    public TenantQuotaMiddleware(ConfigCenter configCenter,
            ObjectProvider<StringRedisTemplate> redisProvider) {
        this.configCenter = configCenter;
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
     * ① 无租户 → fail-open 放行；② 读 ConfigCenter 得租户/用户生效配额，均未配置 → fail-open；
     * ③ 每日请求数：INCR 超限即抛 429；④ 租户/用户每日 token：已累计用量达限即抛 429（软限额）；
     * ⑤ 并发会话数：INCR 超限立即回退再抛错；未超则在调用结束时经 doFinally DECR 回退；
     * ⑥ 已配置 token 限额的维度，在下游事件流的每次 {@link ModelCallEndEvent} 上按 usage 增量累计。
     */
    @Override
    public Flux<AgentEvent> onAgent(Agent agent, RuntimeContext ctx, AgentInput input,
            Function<AgentInput, Flux<AgentEvent>> next) {
        // ① 未绑定租户（多租户关闭）时，不施加任何限制。
        String tenant = TenantContext.current();
        if (tenant == null) {
            return next.apply(input);
        }
        // ② 配额覆盖唯一来源是 ConfigCenter；未配置即不限额。
        TenantQuota quota = configCenter.getTenantQuotaConfig(tenant)
                .flatMap(TenantQuotaConfig::toQuota).orElse(null);
        InvocationContext invocation = InvocationContext.current();
        String userId = invocation == null ? null : invocation.userId();
        Long userTokenLimit = userId == null ? null
                : configCenter.getUserQuotaConfig(tenant, userId)
                        .flatMap(UserQuotaConfig::effectiveDailyTokenLimit).orElse(null);
        if (quota == null && userTokenLimit == null) {
            return next.apply(input);
        }

        // ③ 每日请求数（租户维度）。
        if (quota != null && quota.dailyRequestLimit() != null) {
            Long count = safeIncrement(dailyKey(tenant), INCR_DAILY_SCRIPT);
            if (count != null && count > quota.dailyRequestLimit()) {
                throw new QuotaExceededException(tenant, QuotaType.DAILY_REQUEST, quota.dailyRequestLimit());
            }
        }

        // ④ 租户 / 用户每日 token：入口依据已累计用量判定（软限额）。
        if (quota != null && quota.dailyTokenLimit() != null) {
            Long used = safeGet(tenantTokenKey(tenant));
            if (used != null && used >= quota.dailyTokenLimit()) {
                throw new QuotaExceededException(tenant, QuotaType.DAILY_TOKEN, quota.dailyTokenLimit());
            }
        }
        if (userTokenLimit != null) {
            Long used = safeGet(userTokenKey(tenant, userId));
            if (used != null && used >= userTokenLimit) {
                throw new QuotaExceededException(tenant, QuotaType.DAILY_TOKEN, userTokenLimit);
            }
        }

        // ⑤ 并发会话数（租户维度）。
        if (quota != null && quota.concurrentSessionLimit() != null) {
            Long current = safeIncrement(concurrentKey(tenant), INCR_CONCURRENT_SCRIPT);
            if (current != null && current > quota.concurrentSessionLimit()) {
                safeDecrement(concurrentKey(tenant));
                throw new QuotaExceededException(tenant, QuotaType.CONCURRENT_SESSION,
                        quota.concurrentSessionLimit());
            }
            return meter(next.apply(input), tenant, userId, quota, userTokenLimit)
                    .doFinally(signal -> safeDecrement(concurrentKey(tenant)));
        }

        // ⑥ 已配置 token 限额的维度在事件流上累计。
        return meter(next.apply(input), tenant, userId, quota, userTokenLimit);
    }

    /** 按已配置的 token 限额维度，在事件流的模型调用终点累计 usage 增量（仅 ModelCallEndEvent 携带用量）。 */
    private Flux<AgentEvent> meter(Flux<AgentEvent> source, String tenant, String userId,
            TenantQuota quota, Long userTokenLimit) {
        boolean meterTenant = quota != null && quota.dailyTokenLimit() != null;
        if (!meterTenant && userTokenLimit == null) {
            return source;
        }
        return source.doOnNext(event -> {
            if (event instanceof ModelCallEndEvent end && end.getUsage() != null) {
                long delta = end.getUsage().getInputTokens() + (long) end.getUsage().getOutputTokens();
                if (delta <= 0) {
                    return;
                }
                if (meterTenant) {
                    safeIncrementBy(tenantTokenKey(tenant), delta);
                }
                if (userTokenLimit != null) {
                    safeIncrementBy(userTokenKey(tenant, userId), delta);
                }
            }
        });
    }

    /** 读取已累计用量；Redis 缺失/异常时 fail-open 返回 null（调用方据此跳过判定）。 */
    private Long safeGet(String key) {
        try {
            StringRedisTemplate rt = redisProvider.getIfAvailable();
            if (rt == null) {
                return null;
            }
            String value = rt.opsForValue().get(key);
            return value == null ? null : Long.parseLong(value);
        } catch (RuntimeException e) {
            log.warn("[TenantQuota] Redis 计数读取失败，fail-open 跳过判定 key={}：{}", key, e.getMessage());
            return null;
        }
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

    /** token 用量增量累计；Redis 缺失/异常时仅 WARN，不影响事件流（计量不阻断主链路）。 */
    private void safeIncrementBy(String key, long delta) {
        try {
            StringRedisTemplate rt = redisProvider.getIfAvailable();
            if (rt == null) {
                return;
            }
            rt.execute(INCRBY_TOKENS_SCRIPT, List.of(key), String.valueOf(delta));
        } catch (RuntimeException e) {
            log.warn("[TenantQuota] token 计量失败 key={}：{}", key, e.getMessage());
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

    /** 租户每日 token 计量键。 */
    private static String tenantTokenKey(String tenant) {
        return KEY_PREFIX + tenant + ":tokens:daily";
    }

    /** 用户每日 token 计量键：租户 + 用户两段维度。 */
    private static String userTokenKey(String tenant, String userId) {
        return KEY_PREFIX + tenant + ":user:" + userId + ":tokens:daily";
    }
}
