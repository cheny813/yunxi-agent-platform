package io.yunxi.app.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.definition.ActorType;
import io.yunxi.definition.AiBudgetConfig;
import io.yunxi.definition.AiScenePolicy;
import io.yunxi.definition.AiScenes;
import io.yunxi.definition.ChargeMode;
import io.yunxi.definition.CostBearerType;
import io.yunxi.runtime.tenant.InvocationContext;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 归因解析器：平台自耗默认规则、显式转嫁与身份/校验边界测试。 */
class UsageAttributionResolverTest {

    private final InMemoryConfigCenter configCenter = new InMemoryConfigCenter();
    private final UsageAttributionResolver resolver =
            new UsageAttributionResolver(configCenter, "yunxi-platform");

    private static InvocationContext invocation(String tenantId, String userId, String orgId) {
        return new InvocationContext(tenantId, null, userId, "app", "tr",
                orgId == null ? Map.of() : Map.of("org_id", orgId));
    }

    @Test
    void defaultSelfConsumptionScenesArePlatformAbsorbed() {
        for (String scene : new String[] {AiScenes.OPS_DIAGNOSIS, AiScenes.RECIPE_COPILOT,
                AiScenes.DECISION_ASSIST, AiScenes.SMART_REPORT}) {
            UsageAttribution attr = resolver.resolve(scene, invocation("t1", "staff-1", "orgA"), null);
            assertThat(attr.sceneCode()).isEqualTo(scene);
            assertThat(attr.costBearerType()).isEqualTo(CostBearerType.PLATFORM);
            assertThat(attr.costBearerId()).isEqualTo("platform");
            assertThat(attr.chargeMode()).isEqualTo(ChargeMode.PLATFORM_ABSORBED);
            assertThat(attr.tenantId()).isEqualTo("t1");
            assertThat(attr.actorType()).isEqualTo(ActorType.STAFF);
        }
    }

    @Test
    void agentChatDefaultsToTenantCustomerBillable() {
        UsageAttribution attr = resolver.resolve(AiScenes.AGENT_CHAT, invocation("t1", "u1", null), null);
        assertThat(attr.costBearerType()).isEqualTo(CostBearerType.TENANT);
        assertThat(attr.costBearerId()).isEqualTo("t1");
        assertThat(attr.chargeMode()).isEqualTo(ChargeMode.CUSTOMER_BILLABLE);
        assertThat(attr.actorType()).isEqualTo(ActorType.END_USER);
    }

    @Test
    void explicitPolicyTransfersToOrgAndFallsBackHintsWhenInvocationAbsent() {
        configCenter.registerAiScenePolicy(new AiScenePolicy(AiScenes.RECIPE_COPILOT,
                CostBearerType.ORG, ChargeMode.CUSTOMER_BILLABLE, null));
        UsageAttribution attr = resolver.resolve(AiScenes.RECIPE_COPILOT, null,
                new UsageAttributionResolver.ContextHints("t9", "org-t9", "chef-1", ActorType.STAFF));
        assertThat(attr.tenantId()).isEqualTo("t9");
        assertThat(attr.costBearerType()).isEqualTo(CostBearerType.ORG);
        assertThat(attr.costBearerId()).isEqualTo("org-t9");
        assertThat(attr.chargeMode()).isEqualTo(ChargeMode.CUSTOMER_BILLABLE);

        assertThatThrownBy(() -> resolver.resolve(AiScenes.RECIPE_COPILOT, null,
                new UsageAttributionResolver.ContextHints("t9", "", "chef-1", ActorType.STAFF)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void verifiedInvocationTenantAndOrgOverrideHints() {
        configCenter.registerAiScenePolicy(new AiScenePolicy(AiScenes.DECISION_ASSIST,
                CostBearerType.ORG, ChargeMode.CUSTOMER_BILLABLE, null));
        UsageAttribution attr = resolver.resolve(AiScenes.DECISION_ASSIST, invocation("t1", "u1", "org1"),
                new UsageAttributionResolver.ContextHints("evil-t", "evil-org", "evil-u", ActorType.END_USER));
        assertThat(attr.tenantId()).isEqualTo("t1");
        assertThat(attr.costBearerId()).isEqualTo("org1");
    }

    @Test
    void customSceneRequiresRegistrationPolicyAndBlankTenantUsesPlatformAnchor() {
        assertThatThrownBy(() -> resolver.resolve("CUSTOM_UNREGISTERED", invocation("t1", "u", null), null))
                .isInstanceOf(IllegalArgumentException.class);

        configCenter.registerAiScenePolicy(new AiScenePolicy("CUSTOM_REPORT",
                CostBearerType.PLATFORM, ChargeMode.PLATFORM_ABSORBED, ActorType.SYSTEM_JOB));
        UsageAttribution attr = resolver.resolve("CUSTOM_REPORT", null, null);
        assertThat(attr.sceneCode()).isEqualTo("CUSTOM_REPORT");
        assertThat(attr.tenantId()).isEqualTo("yunxi-platform");
        assertThat(attr.actorType()).isEqualTo(ActorType.SYSTEM_JOB);
        assertThat(AiBudgetConfig.canonicalKey(AiScenes.SMART_REPORT, CostBearerType.ORG, "t1", "org1"))
                .isEqualTo("SMART_REPORT:ORG:t1:org1");
    }
}
