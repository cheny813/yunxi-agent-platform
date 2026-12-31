package io.yunxi.app.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.definition.AiBudgetConfig;
import io.yunxi.definition.AiScenes;
import io.yunxi.definition.ChargeMode;
import io.yunxi.definition.CostBearerType;
import io.yunxi.definition.OrgQuotaConfig;
import io.yunxi.definition.TenantQuotaConfig;
import org.junit.jupiter.api.Test;

/** 直调预算守卫：平台场景桶、客户共享配额桶与多桶预留逆序回滚测试。 */
class AiBudgetGuardTest {

    private final InMemoryConfigCenter configCenter = new InMemoryConfigCenter();
    private final TestRedisMocks redis = new TestRedisMocks();
    private final AiBudgetGuard guard = new AiBudgetGuard(configCenter, redis.provider());

    private static UsageAttribution platformAttr() {
        return new UsageAttribution("t1", io.yunxi.definition.ActorType.STAFF, AiScenes.OPS_DIAGNOSIS,
                CostBearerType.PLATFORM, "platform", ChargeMode.PLATFORM_ABSORBED, "");
    }

    @Test
    void platformSelfConsumptionUsesSceneBudgetOnlyAndSettlesPlatformCost() {
        String sceneKey = AiBudgetConfig.canonicalKey(AiScenes.OPS_DIAGNOSIS, CostBearerType.PLATFORM, "t1", "platform");
        configCenter.registerAiBudgetConfig(new AiBudgetConfig(sceneKey, AiScenes.OPS_DIAGNOSIS,
                CostBearerType.PLATFORM, "yunxi-platform", "platform", 1000L, 10_000_000L, 1_000_000L));
        configCenter.registerTenantQuotaConfig(new TenantQuotaConfig("t1", null, null, null, 100L, 500L, null));

        AiBudgetReservation reservation = guard.reserve(platformAttr());
        assertThat(redis.values.get(QuotaBucketRedis.sceneCostKey(sceneKey))).isEqualTo(1_000_000L);
        assertThat(redis.values).doesNotContainKey(QuotaBucketRedis.tenantCostKey("t1"));

        guard.settle(reservation, 999_999L, 80_000L, 100L);
        assertThat(redis.values.get(QuotaBucketRedis.sceneCostKey(sceneKey))).isEqualTo(80_000L);
        assertThat(redis.values.get(QuotaBucketRedis.sceneTokenKey(sceneKey))).isEqualTo(100L);
        assertThat(redis.values).doesNotContainKey(QuotaBucketRedis.tenantCostKey("t1"));
        assertThat(redis.values).doesNotContainKey(QuotaBucketRedis.tenantTokenKey("t1"));
    }

    @Test
    void customerBillableSharesCustomerCostBucketAndSecondBucketFailureRollsBackFirst() {
        UsageAttribution customerAttr = new UsageAttribution("t1", io.yunxi.definition.ActorType.STAFF,
                AiScenes.OPS_DIAGNOSIS, CostBearerType.TENANT, "t1", ChargeMode.CUSTOMER_BILLABLE, "");
        String sceneKey = AiBudgetConfig.canonicalKey(AiScenes.OPS_DIAGNOSIS, CostBearerType.TENANT, "t1", "t1");
        configCenter.registerAiBudgetConfig(new AiBudgetConfig(sceneKey, AiScenes.OPS_DIAGNOSIS,
                CostBearerType.TENANT, "t1", "t1", null, 50_000_000L, 1_000_000L));
        configCenter.registerTenantQuotaConfig(new TenantQuotaConfig("t1", null, null, null, null, 500_000L, 1_000_000L));

        assertThatThrownBy(() -> guard.reserve(customerAttr)).isInstanceOf(AiBudgetExceededException.class);

        assertThat(redis.values.getOrDefault(QuotaBucketRedis.sceneCostKey(sceneKey), 0L)).isEqualTo(0L);
        assertThat(redis.values.getOrDefault(QuotaBucketRedis.tenantCostKey("t1"), 0L)).isEqualTo(0L);
    }

    @Test
    void customerBillableSuccessfulReservationSettlesBothSceneAndCustomerBuckets() {
        UsageAttribution customerAttr = new UsageAttribution("t1", io.yunxi.definition.ActorType.END_USER,
                AiScenes.AGENT_CHAT, CostBearerType.TENANT, "t1", ChargeMode.CUSTOMER_BILLABLE, "");
        configCenter.registerTenantQuotaConfig(new TenantQuotaConfig("t1", null, null, null, 10_000L, 5_000_000L, 1_000_000L));

        AiBudgetReservation reservation = guard.reserve(customerAttr);
        assertThat(redis.values.get(QuotaBucketRedis.tenantCostKey("t1"))).isEqualTo(1_000_000L);

        guard.settle(reservation, 250_000L, 999_999L, 300L);
        assertThat(redis.values.get(QuotaBucketRedis.tenantCostKey("t1"))).isEqualTo(250_000L);
        assertThat(redis.values.get(QuotaBucketRedis.tenantTokenKey("t1"))).isEqualTo(300L);
    }

    @Test
    void customerBillableTenantBearerWithOrgContextSharesOrgQuotaAndBlocksOnLimit() {
        UsageAttribution attr = new UsageAttribution("t1", io.yunxi.definition.ActorType.STAFF,
                AiScenes.RECIPE_COPILOT, CostBearerType.TENANT, "t1", ChargeMode.CUSTOMER_BILLABLE, "orgA");
        configCenter.registerOrgQuotaConfig(new OrgQuotaConfig("t1", "orgA", null, null, 300_000L));

        // 单次预留 1M 超出机构成本上限 0.3M：机构桶拒绝并回滚，无场景桶残留
        assertThatThrownBy(() -> guard.reserve(attr)).isInstanceOf(AiBudgetExceededException.class);
        assertThat(redis.values.getOrDefault(QuotaBucketRedis.orgCostKey("t1", "orgA"), 0L)).isEqualTo(0L);

        // 机构 token 上限同样生效
        configCenter.registerOrgQuotaConfig(new OrgQuotaConfig("t1", "orgA", null, 100L, null));
        UsageAttribution tokenAttr = new UsageAttribution("t1", io.yunxi.definition.ActorType.STAFF,
                AiScenes.RECIPE_COPILOT, CostBearerType.TENANT, "t1", ChargeMode.CUSTOMER_BILLABLE, "orgA");
        AiBudgetReservation reservation = guard.reserve(tokenAttr);
        guard.settle(reservation, 0L, 0L, 120L);
        assertThat(redis.values.get(QuotaBucketRedis.orgTokenKey("t1", "orgA"))).isEqualTo(120L);
    }

    @Test
    void tokenSoftLimitReachedRollsBackCostReservationBeforeRejecting() {
        String sceneKey = AiBudgetConfig.canonicalKey(AiScenes.OPS_DIAGNOSIS, CostBearerType.PLATFORM, "t1", "platform");
        configCenter.registerAiBudgetConfig(new AiBudgetConfig(sceneKey, AiScenes.OPS_DIAGNOSIS,
                CostBearerType.PLATFORM, "yunxi-platform", "platform", 100L, 10_000_000L, 1_000_000L));
        redis.values.put(QuotaBucketRedis.sceneTokenKey(sceneKey), 100L);

        assertThatThrownBy(() -> guard.reserve(platformAttr())).isInstanceOf(AiBudgetExceededException.class);
        assertThat(redis.values.getOrDefault(QuotaBucketRedis.sceneCostKey(sceneKey), 0L)).isEqualTo(0L);
    }

    @Test
    void rollbackReversesAllReservedAmountsWithoutTouchingTokens() {
        String sceneKey = AiBudgetConfig.canonicalKey(AiScenes.OPS_DIAGNOSIS, CostBearerType.PLATFORM, "t1", "platform");
        configCenter.registerAiBudgetConfig(new AiBudgetConfig(sceneKey, AiScenes.OPS_DIAGNOSIS,
                CostBearerType.PLATFORM, "yunxi-platform", "platform", null, 10_000_000L, 1_000_000L));
        AiBudgetReservation reservation = guard.reserve(platformAttr());
        guard.rollback(reservation);
        guard.rollback(reservation);

        assertThat(redis.values.getOrDefault(QuotaBucketRedis.sceneCostKey(sceneKey), 0L)).isEqualTo(0L);
    }
}
