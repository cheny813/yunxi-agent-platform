package io.yunxi.app.billing;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.AiBudgetConfig;
import io.yunxi.definition.ChargeMode;
import io.yunxi.definition.OrgQuotaConfig;
import io.yunxi.definition.TenantQuotaConfig;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 直调模型预算守卫：在模型订阅前按固定顺序预留场景成本桶与客户共享成本桶，失败逆序回滚。
 *
 * <p>平台自耗（{@code PLATFORM_ABSORBED}）只作用于场景预算桶，绝不读写客户配额桶；
 * 客户可计费（{@code CUSTOMER_BILLABLE}）叠加既有客户租户/机构的 token 与成本桶，与客户 Agent 流量共用同一上限。</p>
 */
public final class AiBudgetGuard {

    private static final Logger log = LoggerFactory.getLogger(AiBudgetGuard.class);

    /** 与既有配额中间件一致的默认单次金额预留（微元）。 */
    public static final long DEFAULT_RESERVE_MICROS = 1_000_000L;

    private final ConfigCenter configCenter;
    private final ObjectProvider<StringRedisTemplate> redisProvider;

    public AiBudgetGuard(ConfigCenter configCenter, ObjectProvider<StringRedisTemplate> redisProvider) {
        this.configCenter = configCenter;
        this.redisProvider = redisProvider;
    }

    /**
     * 在模型执行前完成预算检查与金额预留；超限时回滚已预留桶并抛 {@link AiBudgetExceededException}。
     * Redis 不可用时按既有配额语义 fail-open 放行（不落本地状态）。
     */
    public AiBudgetReservation reserve(UsageAttribution attribution) {
        AiBudgetReservation reservation = new AiBudgetReservation();
        StringRedisTemplate redis = redisProvider.getIfAvailable();
        try {
            String sceneBudgetKey = AiBudgetConfig.canonicalKey(attribution.sceneCode(),
                    attribution.costBearerType(), attribution.tenantId(), attribution.costBearerId());
            AiBudgetConfig sceneBudget = configCenter.getAiBudgetConfig(sceneBudgetKey).orElse(null);
            if (sceneBudget != null && sceneBudget.hasAnyLimit()) {
                if (sceneBudget.dailyTokenLimit() != null) {
                    String tokenKey = QuotaBucketRedis.sceneTokenKey(sceneBudgetKey);
                    reservation.addTokenKey(tokenKey);
                    long used = readLong(redis, tokenKey);
                    if (used >= sceneBudget.dailyTokenLimit()) {
                        throw new AiBudgetExceededException(sceneBudgetKey, "TOKEN",
                                sceneBudget.dailyTokenLimit(), "scene token budget exceeded: " + sceneBudgetKey);
                    }
                }
                if (sceneBudget.dailyCostLimitMicros() != null) {
                    long reserve = reserveOrDefault(sceneBudget.dailyCostReserveMicros());
                    reserveCost(redis, reservation, QuotaBucketRedis.sceneCostKey(sceneBudgetKey),
                            reserve, sceneBudget.dailyCostLimitMicros(), true, sceneBudgetKey);
                }
            }

            if (attribution.chargeMode() == ChargeMode.CUSTOMER_BILLABLE) {
                TenantQuotaConfig tenantQuota = configCenter
                        .getTenantQuotaConfig(attribution.tenantId()).orElse(null);
                if (tenantQuota != null) {
                    applyCustomerTenantBucket(redis, reservation, attribution.tenantId(), tenantQuota);
                }
                if (attribution.orgId() != null && !attribution.orgId().isBlank()) {
                    OrgQuotaConfig orgQuota = configCenter
                            .getOrgQuotaConfig(attribution.tenantId(), attribution.orgId()).orElse(null);
                    if (orgQuota != null) {
                        applyCustomerOrgBucket(redis, reservation, attribution.tenantId(), orgQuota);
                    }
                }
            }
            return reservation;
        } catch (AiBudgetExceededException e) {
            rollbackCostReservations(redis, reservation);
            throw e;
        } catch (RuntimeException e) {
            log.warn("[AiBudget] Redis 预算预留异常，回滚已预留桶并 fail-open 放行：{}", e.getMessage());
            rollbackCostReservations(redis, reservation);
            reservation.tokenKeys().clear();
            return reservation;
        }
    }

    /** 模型流结束（完成或带 usage 的部分失败）时按实际成本修正预留差额并累加 token 桶。 */
    public void settle(AiBudgetReservation reservation, long customerActualCostMicros,
            long platformActualCostMicros, long tokenDelta) {
        if (reservation == null || !reservation.markCompleted()) {
            return;
        }
        StringRedisTemplate redis = redisProvider.getIfAvailable();
        for (AiBudgetReservation.CostBucket bucket : reservation.costBuckets()) {
            long actual = bucket.platformPriceScope() ? platformActualCostMicros : customerActualCostMicros;
            executeCost(redis, bucket.key(), actual - bucket.reserveMicros());
        }
        if (tokenDelta > 0) {
            for (String tokenKey : reservation.tokenKeys()) {
                executeTokens(redis, tokenKey, tokenDelta);
            }
        }
    }

    /** 模型未产生任何 usage 即失败/取消时全额回滚已预留金额桶。 */
    public void rollback(AiBudgetReservation reservation) {
        if (reservation == null || !reservation.markCompleted()) {
            return;
        }
        rollbackCostReservations(redisProvider.getIfAvailable(), reservation);
    }

    private void applyCustomerTenantBucket(StringRedisTemplate redis, AiBudgetReservation reservation,
            String tenantId, TenantQuotaConfig quota) {
        if (quota.dailyTokenLimit() != null) {
            String tokenKey = QuotaBucketRedis.tenantTokenKey(tenantId);
            reservation.addTokenKey(tokenKey);
            if (readLong(redis, tokenKey) >= quota.dailyTokenLimit()) {
                throw new AiBudgetExceededException(tenantId, "TOKEN",
                        quota.dailyTokenLimit(), "tenant daily token quota exceeded: " + tenantId);
            }
        }
        if (quota.dailyCostLimit() != null) {
            long reserve = reserveOrDefault(quota.dailyCostReserve());
            reserveCost(redis, reservation, QuotaBucketRedis.tenantCostKey(tenantId),
                    reserve, quota.dailyCostLimit(), false, tenantId);
        }
    }

    private void applyCustomerOrgBucket(StringRedisTemplate redis, AiBudgetReservation reservation,
            String tenantId, OrgQuotaConfig quota) {
        if (quota.dailyTokenLimit() != null) {
            String tokenKey = QuotaBucketRedis.orgTokenKey(tenantId, quota.orgId());
            reservation.addTokenKey(tokenKey);
            if (readLong(redis, tokenKey) >= quota.dailyTokenLimit()) {
                throw new AiBudgetExceededException(tenantId, "TOKEN",
                        quota.dailyTokenLimit(), "org daily token quota exceeded: " + quota.orgId());
            }
        }
        if (quota.dailyCostLimit() != null) {
            long reserve = reserveOrDefault(null);
            reserveCost(redis, reservation, QuotaBucketRedis.orgCostKey(tenantId, quota.orgId()),
                    reserve, quota.dailyCostLimit(), false, tenantId + ":" + quota.orgId());
        }
    }

    private void reserveCost(StringRedisTemplate redis, AiBudgetReservation reservation, String key,
            long reserve, long limitMicros, boolean platformScope, String label) {
        Long after = executeCost(redis, key, reserve);
        if (after != null) {
            reservation.addCostBucket(key, reserve, platformScope);
            if (after > limitMicros) {
                throw new AiBudgetExceededException(label, "COST", limitMicros,
                        "cost budget exceeded: " + label);
            }
        }
    }

    private void rollbackCostReservations(StringRedisTemplate redis, AiBudgetReservation reservation) {
        for (int i = reservation.costBuckets().size() - 1; i >= 0; i--) {
            AiBudgetReservation.CostBucket bucket = reservation.costBuckets().get(i);
            executeCost(redis, bucket.key(), -bucket.reserveMicros());
        }
        reservation.costBuckets().clear();
    }

    private Long executeCost(StringRedisTemplate redis, String key, long delta) {
        if (redis == null) {
            return null;
        }
        try {
            return redis.execute(QuotaBucketRedis.COST_BUCKET_SCRIPT, List.of(key), String.valueOf(delta));
        } catch (RuntimeException e) {
            log.warn("[AiBudget] Redis 金额桶脚本失败（fail-open）key={}：{}", key, e.getMessage());
            return null;
        }
    }

    private void executeTokens(StringRedisTemplate redis, String key, long delta) {
        if (redis == null) {
            return;
        }
        try {
            redis.execute(QuotaBucketRedis.INCRBY_TOKENS_SCRIPT, List.of(key), String.valueOf(delta));
        } catch (RuntimeException e) {
            log.warn("[AiBudget] Redis token 桶累加失败 key={}：{}", key, e.getMessage());
        }
    }

    private long readLong(StringRedisTemplate redis, String key) {
        if (redis == null) {
            return 0L;
        }
        try {
            String value = redis.opsForValue().get(key);
            return value == null ? 0L : Long.parseLong(value);
        } catch (RuntimeException e) {
            log.warn("[AiBudget] Redis token 桶读取失败按 0 处理 key={}：{}", key, e.getMessage());
            return 0L;
        }
    }

    private static long reserveOrDefault(Long configured) {
        return configured != null && configured > 0 ? configured : DEFAULT_RESERVE_MICROS;
    }
}
