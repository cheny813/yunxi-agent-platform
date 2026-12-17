package io.yunxi.app.billing;

import io.yunxi.definition.PriceHit;
import io.yunxi.definition.TokenClass;
import io.yunxi.definition.TokenPrice;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 价目服务：价目表的唯一写/读入口，真相源是 DB 的 append-only 版本行。
 *
 * <p>价目键为「租户 × 模型 × token 类别」：modelId 是框架模型 id（provider:model，与用量账本
 * model_id / 路由决策同一命名空间），空串表示租户默认兜底价。写入一条新价目 = 同一事务内关闭
 * 同键当前生效版本 + 插入新版本；拒绝早于最新生效起点的回填，保证时间线单调。查询按
 * {@code valid_from <= t < valid_to} 命中，边界含起不含止；计价解析先按精确模型命中，
 * 未命中回退兜底价，两者都未命中返回 null（账单据此标记未计价行）。
 *
 * <p>计价读取带短 TTL 内存镜像：价目是低频写、高频读的治理配置，运行时闸门在每次模型调用
 * 结算时都要命中单价，直查 DB 不可接受。镜像在写入时整表失效，跨实例以 TTL 到期最终一致
 * （改价生效延迟上限 = TTL），命中与未命中都缓存以防穿透。
 */
public class PriceService {

    /** 内存镜像 TTL：跨实例改价最终一致的延迟上限。 */
    private static final long CACHE_TTL_MILLIS = 60_000L;

    /** 价目存储出口。 */
    private final BillingStore store;

    /** 版本行镜像键：租户 × 归一模型 × 类别。 */
    private record CacheKey(String tenantId, String modelId, TokenClass tokenClass) {
    }

    /** 镜像值：该键的全部版本行（append-only 只增不减）+ 缓存时刻。 */
    private record CachedVersions(List<TokenPrice> versions, long cachedAt) {
    }

    /** 价目版本行镜像（TTL 见类注释；写入时整表失效）。 */
    private final Map<CacheKey, CachedVersions> cache = new ConcurrentHashMap<>();

    /** 注入存储构造服务。 */
    public PriceService(BillingStore store) {
        this.store = store;
    }

    /**
     * 写入一条价目版本：关闭同键当前生效版本 + 插入新版本（单事务）。
     *
     * @param tenantId  归属租户
     * @param modelId   框架模型 id（provider:model）；null/空白归一为空串（租户默认兜底价）
     * @param tokenClass token 类别
     * @param pricePerMillion 每百万 token 单价（非负）
     * @param validFrom 生效起点（定宽 ISO-8601）
     */
    public void write(String tenantId, String modelId, TokenClass tokenClass,
            BigDecimal pricePerMillion, String validFrom) {
        String model = normalizeModel(modelId);
        if (tenantId == null || tenantId.isBlank() || tokenClass == null
                || pricePerMillion == null || pricePerMillion.signum() < 0
                || validFrom == null || validFrom.isBlank()) {
            throw new IllegalArgumentException("价目参数非法（租户/类别/单价非负/生效起点必填）");
        }
        List<TokenPrice> history = store.listPrices(tenantId, model, tokenClass);
        String latestFrom = history.stream()
                .map(TokenPrice::validFrom)
                .max(Comparator.naturalOrder())
                .orElse(null);
        if (latestFrom != null && validFrom.compareTo(latestFrom) <= 0) {
            throw new IllegalArgumentException("新价目生效起点必须晚于最新版本: " + latestFrom);
        }
        String now = UsageLedgerStore.fixedWidth(Instant.now());
        store.writeVersion(new TokenPrice(tenantId, model, tokenClass, pricePerMillion, validFrom, null, now));
        cache.clear();
    }

    /**
     * 列出某租户的全部价目版本，可按模型与类别过滤，供管理端历史查看。
     * modelId 传 null 表示不按模型过滤（空串过滤租户默认兜底价）。
     */
    public List<TokenPrice> history(String tenantId, String modelId, TokenClass tokenClass) {
        return store.listPrices(tenantId, modelId, tokenClass);
    }

    /**
     * 解析某模型某时刻的命中价目：先按精确模型命中，未命中回退租户默认兜底价（modelId 空串版本）；
     * 两者都未命中返回 null（账单据此标记未计价行）。读取经内存镜像（TTL 见类注释）。
     */
    public PriceHit resolve(String tenantId, String modelId, TokenClass tokenClass, String instant) {
        String model = normalizeModel(modelId);
        PriceHit hit = hitInVersions(versionsFor(tenantId, model, tokenClass), instant);
        if (hit == null && !model.isEmpty()) {
            hit = hitInVersions(versionsFor(tenantId, "", tokenClass), instant);
        }
        return hit;
    }

    /**
     * 解析一次模型调用的实际金额（单位微元，1e-6 元）：INPUT / OUTPUT 分别按各自命中价目
     * 换算后相加。换算是纯整数——单价（元/百万 token）× token 数即微元数，无除法无浮点。
     * 任一类别未命中价目（精确 + 兜底都无）该类别计 0，与账单未计价行口径一致。
     * 存储读取失败向上抛出，由调用方决定降级语义。
     */
    public long resolveCostMicros(String tenantId, String modelId, long inputTokens, long outputTokens,
            String instant) {
        long cost = 0;
        PriceHit input = resolve(tenantId, modelId, TokenClass.INPUT, instant);
        if (input != null) {
            cost += priceTimesTokens(input.pricePerMillion(), inputTokens);
        }
        PriceHit output = resolve(tenantId, modelId, TokenClass.OUTPUT, instant);
        if (output != null) {
            cost += priceTimesTokens(output.pricePerMillion(), outputTokens);
        }
        return cost;
    }

    /** 单价（元/百万）× token 数 → 微元；乘积必为 1e-6 元整数倍，溢出视为非法价目/用量抛出。 */
    private static long priceTimesTokens(BigDecimal pricePerMillion, long tokens) {
        return pricePerMillion.multiply(BigDecimal.valueOf(tokens)).longValueExact();
    }

    /** 版本行镜像读取：TTL 内取镜像，过期或缺失时读穿透存储。 */
    private List<TokenPrice> versionsFor(String tenantId, String model, TokenClass tokenClass) {
        CacheKey key = new CacheKey(tenantId, model, tokenClass);
        CachedVersions cached = cache.get(key);
        if (cached != null && Instant.now().toEpochMilli() - cached.cachedAt() < CACHE_TTL_MILLIS) {
            return cached.versions();
        }
        List<TokenPrice> versions = store.listPrices(tenantId, model, tokenClass);
        cache.put(key, new CachedVersions(versions, Instant.now().toEpochMilli()));
        return versions;
    }

    /** 版本行本地边界命中：{@code valid_from <= t < valid_to}，取 valid_from 不晚于 t 的最新版本。 */
    private static PriceHit hitInVersions(List<TokenPrice> versions, String instant) {
        return versions.stream()
                .filter(v -> v.validFrom().compareTo(instant) <= 0
                        && (v.validTo() == null || instant.compareTo(v.validTo()) < 0))
                .max(Comparator.comparing(TokenPrice::validFrom))
                .map(v -> new PriceHit(v.pricePerMillion(), v.validFrom()))
                .orElse(null);
    }

    /** modelId null 归一为空串（空串语义 = 租户默认兜底价），其余原样返回。 */
    private static String normalizeModel(String modelId) {
        return modelId == null ? "" : modelId;
    }
}
