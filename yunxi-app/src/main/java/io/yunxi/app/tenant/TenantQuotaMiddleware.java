package io.yunxi.app.tenant;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ModelCallEndEvent;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.yunxi.app.billing.PriceService;
import io.yunxi.app.billing.UsageLedgerMiddleware;
import io.yunxi.app.billing.UsageLedgerStore;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.OrgQuotaConfig;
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

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

/**
 * 租户配额中间件（order=100，协议无关横切闸门，挂入 {@code protocolAgnosticMiddlewares} 单一接线点）。
 *
 * <p>职责（单一）：在每次 Agent 调用入口，按租户与用户两个维度强制执行配额——
 * ① 每日请求数（固定 24h 窗口）；② 并发会话数（在途调用数计数）；③ 每日 token（模型调用
 * input+output 累计，{@code ModelCallEndEvent.getUsage()} 的 provider 报告口径，软限额）；
 * ④ 每日金额（强限额，预留-结算两阶段）。租户维度作用于整租户；用户维度（{@link UserQuotaConfig}）
 * 作用于租户内单个用户；机构聚合维度（{@link OrgQuotaConfig}）作用于机构下所有用户之和。
 * 任一维度超限即 fail-closed 抛出 {@link QuotaExceededException}（由 {@code TenantQuotaExceptionHandler}
 * 映射 429）。
 *
 * <p>金额强限额语义：token 数在调用结束才由 provider 报告，请求前的精确金额不可知，因此金额
 * 闸门采用「预留-结算」两阶段——入口按单次调用预估金额原子预留（INCRBY），预留后累计超限即
 * 回退全部已预留桶并拒绝；调用结束按实际金额（{@link PriceService} 按用量时刻命中价目换算微元）
 * 一次性修正差额。预留 ≥ 实际即零超支；超支被限制在预估误差内。单次调用的多个模型调用事件
 * 累计后统一结算。预留额取 {@link TenantQuotaConfig#dailyCostReserve()}，未配置时用内置默认
 * （{@link #DEFAULT_COST_RESERVE_MICROS}）。
 *
 * <p>配额覆盖的唯一权威存储是 {@link ConfigCenter}（Web 管理端写入，PostgreSQL 持久化 +
 * 跨实例失效广播）；未配置即不限额（fail-open）。计量仅在对应限额已配置时进行，
 * 写入复用平台全局 {@link StringRedisTemplate}（跨实例一致）；每日窗口经 Lua 原子 INCRBY+EXPIRE。
 *
 * <p>软限额边界：入口判定依据的是已累计用量，当次调用自身的 token 消耗要到模型调用结束才计入，
 * 实际用量可能超出限值一次调用的幅度——与每日请求数「先计数后判定」的精度同级。金额维度
 * 不受此边界影响（预留已把当次调用计入判定）。
 */
public class TenantQuotaMiddleware implements MiddlewareBase {

    /** 降级与超限日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(TenantQuotaMiddleware.class);

    /** 单次调用金额预留默认值（微元，1e-6 元 = 1 元）：管理员未显式配置预留时的保守默认。 */
    static final long DEFAULT_COST_RESERVE_MICROS = 1_000_000L;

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
    /**
     * 金额桶脚本（预留 / 结算共用）：INCRBY ARGV[1]（可为负）；结果 ≤0 时删键（桶重新开始，
     * 同时兜住「预留与结算之间恰好 24h 过期后负修正创建无 TTL 负键」的边界），其余情况无 TTL 时补 24h 窗口。
     */
    private static final RedisScript<Long> COST_BUCKET_SCRIPT = RedisScript.of(
            "local v = redis.call('incrby', KEYS[1], ARGV[1])\n"
                    + "if v <= 0 then redis.call('del', KEYS[1])\n"
                    + "elseif redis.call('ttl', KEYS[1]) < 0 then redis.call('expire', KEYS[1], 86400) end\nreturn v",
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
    /** 价目服务延迟提供者：金额维度已配置但缺失时，金额按 0 计入（计量降级，闸门仍生效）。 */
    private final ObjectProvider<PriceService> priceServiceProvider;

    /** 注入配置中心、Redis 提供者与价目服务提供者构造中间件。 */
    public TenantQuotaMiddleware(ConfigCenter configCenter,
            ObjectProvider<StringRedisTemplate> redisProvider,
            ObjectProvider<PriceService> priceServiceProvider) {
        this.configCenter = configCenter;
        this.redisProvider = redisProvider;
        this.priceServiceProvider = priceServiceProvider;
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
     * ① 无租户 → fail-open 放行；② 读 ConfigCenter 得租户/用户/机构生效配额，均未配置 → fail-open；
     * ③ 每日请求数：INCR 超限即抛 429；④ 租户/用户/机构每日 token：已累计用量达限即抛 429（软限额）；
     * ⑤ 并发会话数：INCR 超限立即回退再抛错；⑥ 每日金额（强限额）：三桶顺序预留单次调用预估金额，
     * 任一桶预留后超限即回退全部已预留桶并抛 429；⑦ 事件流上按已配置维度计量（token 增量、
     * 金额按实际用量累计），调用结束统一结算金额差额并回退并发计数。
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
        Long userCostLimit = userId == null ? null
                : configCenter.getUserQuotaConfig(tenant, userId)
                        .flatMap(UserQuotaConfig::effectiveDailyCostLimit).orElse(null);
        // 机构聚合配额：仅当入站身份带 org scope 时读取；键不含 userId，机构下所有用户共享一桶。
        String orgId = invocation == null ? null : invocation.orgId();
        OrgQuotaConfig orgQuota = orgId == null || orgId.isBlank() ? null
                : configCenter.getOrgQuotaConfig(tenant, orgId).orElse(null);
        if (orgQuota != null && !orgQuota.hasAnyLimit()) {
            orgQuota = null;
        }
        if (quota == null && userTokenLimit == null && userCostLimit == null && orgQuota == null) {
            return next.apply(input);
        }

        // ③ 每日请求数（租户维度 + 机构聚合维度）。
        if (quota != null && quota.dailyRequestLimit() != null) {
            Long count = safeExecute(dailyKey(tenant), INCR_DAILY_SCRIPT);
            if (count != null && count > quota.dailyRequestLimit()) {
                throw new QuotaExceededException(tenant, QuotaType.DAILY_REQUEST, quota.dailyRequestLimit());
            }
        }
        if (orgQuota != null && orgQuota.dailyRequestLimit() != null) {
            Long count = safeExecute(orgDailyKey(tenant, orgId), INCR_DAILY_SCRIPT);
            if (count != null && count > orgQuota.dailyRequestLimit()) {
                throw new QuotaExceededException(tenant, QuotaType.ORG_DAILY_REQUEST,
                        orgQuota.dailyRequestLimit(), orgId);
            }
        }

        // ④ 租户 / 用户 / 机构每日 token：入口依据已累计用量判定（软限额）。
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
        if (orgQuota != null && orgQuota.dailyTokenLimit() != null) {
            Long used = safeGet(orgTokenKey(tenant, orgId));
            if (used != null && used >= orgQuota.dailyTokenLimit()) {
                throw new QuotaExceededException(tenant, QuotaType.ORG_DAILY_TOKEN,
                        orgQuota.dailyTokenLimit(), orgId);
            }
        }

        // ⑤ 并发会话数（租户维度）。
        boolean concurrentGate = quota != null && quota.concurrentSessionLimit() != null;
        if (concurrentGate) {
            Long current = safeExecute(concurrentKey(tenant), INCR_CONCURRENT_SCRIPT);
            if (current != null && current > quota.concurrentSessionLimit()) {
                safeExecute(concurrentKey(tenant), DECR_SCRIPT);
                throw new QuotaExceededException(tenant, QuotaType.CONCURRENT_SESSION,
                        quota.concurrentSessionLimit());
            }
        }

        // ⑥ 每日金额强限额：预留单次调用预估金额；任一桶超限回退全部已预留桶再抛 429。
        long reserve = quota != null && quota.dailyCostLimit() != null && quota.dailyCostReserve() != null
                ? quota.dailyCostReserve() : DEFAULT_COST_RESERVE_MICROS;
        List<Runnable> reserveRollbacks = new ArrayList<>();
        if (quota != null && quota.dailyCostLimit() != null) {
            Long after = safeExecute(tenantCostKey(tenant), COST_BUCKET_SCRIPT, String.valueOf(reserve));
            if (after != null) {
                reserveRollbacks.add(() ->
                        safeExecute(tenantCostKey(tenant), COST_BUCKET_SCRIPT, String.valueOf(-reserve)));
                if (after > quota.dailyCostLimit()) {
                    reserveRollbacks.forEach(Runnable::run);
                    throw new QuotaExceededException(tenant, QuotaType.DAILY_COST, quota.dailyCostLimit());
                }
            }
        }
        if (userCostLimit != null) {
            Long after = safeExecute(userCostKey(tenant, userId), COST_BUCKET_SCRIPT, String.valueOf(reserve));
            if (after != null) {
                reserveRollbacks.add(() ->
                        safeExecute(userCostKey(tenant, userId), COST_BUCKET_SCRIPT, String.valueOf(-reserve)));
                if (after > userCostLimit) {
                    reserveRollbacks.forEach(Runnable::run);
                    throw new QuotaExceededException(tenant, QuotaType.DAILY_COST, userCostLimit);
                }
            }
        }
        if (orgQuota != null && orgQuota.dailyCostLimit() != null) {
            Long after = safeExecute(orgCostKey(tenant, orgId), COST_BUCKET_SCRIPT, String.valueOf(reserve));
            if (after != null) {
                reserveRollbacks.add(() ->
                        safeExecute(orgCostKey(tenant, orgId), COST_BUCKET_SCRIPT, String.valueOf(-reserve)));
                if (after > orgQuota.dailyCostLimit()) {
                    reserveRollbacks.forEach(Runnable::run);
                    throw new QuotaExceededException(tenant, QuotaType.ORG_DAILY_COST,
                            orgQuota.dailyCostLimit(), orgId);
                }
            }
        }

        // ⑦ 事件流计量（token 增量 + 金额实际用量累计）与收尾（金额结算、并发回退）。
        Flux<AgentEvent> metered = meter(next.apply(input), tenant, userId, orgId, ctx,
                quota, userTokenLimit, userCostLimit, orgQuota, reserve);
        if (concurrentGate) {
            metered = metered.doFinally(signal -> safeExecute(concurrentKey(tenant), DECR_SCRIPT));
        }
        return metered;
    }

    /**
     * 按已配置的维度在事件流上计量：token 维度在每次 {@link ModelCallEndEvent} 增量累计；
     * 金额维度把本次调用的全部模型调用事件按实际用量换算微元累计，调用结束（doFinally）
     * 对每个预留过的桶一次性结算「实际金额 − 预留」差额。
     */
    private Flux<AgentEvent> meter(Flux<AgentEvent> source, String tenant, String userId, String orgId,
            RuntimeContext ctx, TenantQuota quota, Long userTokenLimit, Long userCostLimit,
            OrgQuotaConfig orgQuota, long reserve) {
        boolean meterTenant = quota != null && quota.dailyTokenLimit() != null;
        boolean meterOrg = orgQuota != null && orgQuota.dailyTokenLimit() != null;
        boolean meterCostTenant = quota != null && quota.dailyCostLimit() != null;
        boolean meterCostUser = userCostLimit != null;
        boolean meterCostOrg = orgQuota != null && orgQuota.dailyCostLimit() != null;
        boolean meterCost = meterCostTenant || meterCostUser || meterCostOrg;
        if (!meterTenant && userTokenLimit == null && !meterOrg && !meterCost) {
            return source;
        }
        AtomicLong costAccumulated = new AtomicLong();
        Flux<AgentEvent> metered = source.doOnNext(event -> {
            if (event instanceof ModelCallEndEvent end && end.getUsage() != null) {
                long delta = billableTokens(end);
                if (delta <= 0) {
                    return;
                }
                if (meterTenant) {
                    safeExecute(tenantTokenKey(tenant), INCRBY_TOKENS_SCRIPT, String.valueOf(delta));
                }
                if (userTokenLimit != null) {
                    safeExecute(userTokenKey(tenant, userId), INCRBY_TOKENS_SCRIPT, String.valueOf(delta));
                }
                if (meterOrg) {
                    safeExecute(orgTokenKey(tenant, orgId), INCRBY_TOKENS_SCRIPT, String.valueOf(delta));
                }
                if (meterCost) {
                    costAccumulated.addAndGet(resolveCallCost(tenant, ctx, end));
                }
            }
        });
        if (meterCost) {
            return metered.doFinally(signal -> settleCost(tenant, userId, orgId,
                    costAccumulated.get(), reserve, meterCostTenant, meterCostUser, meterCostOrg));
        }
        return metered;
    }

    /** 结算：对每个预留过的金额桶修正「实际金额 − 预留」差额（可为负，纯回退预留超出部分）。 */
    private void settleCost(String tenant, String userId, String orgId, long actualCost, long reserve,
            boolean tenantBucket, boolean userBucket, boolean orgBucket) {
        long adjustment = actualCost - reserve;
        if (tenantBucket) {
            safeExecute(tenantCostKey(tenant), COST_BUCKET_SCRIPT, String.valueOf(adjustment));
        }
        if (userBucket) {
            safeExecute(userCostKey(tenant, userId), COST_BUCKET_SCRIPT, String.valueOf(adjustment));
        }
        if (orgBucket) {
            safeExecute(orgCostKey(tenant, orgId), COST_BUCKET_SCRIPT, String.valueOf(adjustment));
        }
    }

    /** 本次模型调用事件的实际金额（微元）：按路由决策模型 + 用量时刻命中价目；价目服务缺失或解析失败按 0 计入。 */
    private long resolveCallCost(String tenant, RuntimeContext ctx, ModelCallEndEvent end) {
        PriceService prices = priceServiceProvider.getIfAvailable();
        if (prices == null) {
            return 0;
        }
        try {
            String modelId = UsageLedgerMiddleware.resolveModelId(ctx);
            return prices.resolveCostMicros(tenant, modelId,
                    end.getUsage().getInputTokens(), (long) end.getUsage().getOutputTokens(),
                    UsageLedgerStore.fixedWidth(Instant.now()));
        } catch (RuntimeException e) {
            log.warn("[TenantQuota] 金额解析失败，本次事件按 0 计入金额桶：{}", e.getMessage());
            return 0;
        }
    }

    /** 可计费 token 口径：input + output（框架 ChatUsage 的缓存/推理/工具 token 均为子集，不重复累加）。 */
    public static long billableTokens(ModelCallEndEvent event) {
        return event.getUsage().getInputTokens() + (long) event.getUsage().getOutputTokens();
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

    /** 原子脚本执行；Redis 缺失/异常时 fail-open 返回 null（调用方据此跳过判定与计量）。 */
    private Long safeExecute(String key, RedisScript<Long> script, String... args) {
        try {
            StringRedisTemplate rt = redisProvider.getIfAvailable();
            if (rt == null) {
                return null;
            }
            return rt.execute(script, List.of(key), (Object[]) args);
        } catch (RuntimeException e) {
            log.warn("[TenantQuota] Redis 计数失败，fail-open 跳过闸门 key={}：{}", key, e.getMessage());
            return null;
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

    /** 机构每日请求计数键：租户 + 机构两段维度，不含 userId（机构下所有用户之和）。 */
    private static String orgDailyKey(String tenant, String orgId) {
        return KEY_PREFIX + tenant + ":org:" + orgId + ":daily";
    }

    /** 机构每日 token 计量键：租户 + 机构两段维度，不含 userId（机构下所有用户之和）。 */
    private static String orgTokenKey(String tenant, String orgId) {
        return KEY_PREFIX + tenant + ":org:" + orgId + ":tokens:daily";
    }

    /** 租户每日金额桶键（强限额预留-结算）。 */
    private static String tenantCostKey(String tenant) {
        return KEY_PREFIX + tenant + ":cost:daily";
    }

    /** 用户每日金额桶键。 */
    private static String userCostKey(String tenant, String userId) {
        return KEY_PREFIX + tenant + ":user:" + userId + ":cost:daily";
    }

    /** 机构每日金额桶键：不含 userId（机构下所有用户之和）。 */
    private static String orgCostKey(String tenant, String orgId) {
        return KEY_PREFIX + tenant + ":org:" + orgId + ":cost:daily";
    }
}
