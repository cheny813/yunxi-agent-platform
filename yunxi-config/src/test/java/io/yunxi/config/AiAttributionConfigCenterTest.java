package io.yunxi.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.yunxi.definition.ActorType;
import io.yunxi.definition.AiBudgetConfig;
import io.yunxi.definition.AiScenePolicy;
import io.yunxi.definition.AiScenes;
import io.yunxi.definition.ChargeMode;
import io.yunxi.definition.CostBearerType;
import org.junit.jupiter.api.Test;

/** AI 场景策略与场景预算在 ConfigCenter 内存实现中的读写、键编码与校验测试。 */
class AiAttributionConfigCenterTest {

    private final ConfigCenter center = new InMemoryConfigCenter();

    @Test
    void scenePolicyRegisterOverwriteGetListAndRemove() {
        center.registerAiScenePolicy(new AiScenePolicy(AiScenes.RECIPE_COPILOT,
                CostBearerType.PLATFORM, ChargeMode.PLATFORM_ABSORBED, ActorType.STAFF));
        center.registerAiScenePolicy(new AiScenePolicy(AiScenes.RECIPE_COPILOT,
                CostBearerType.ORG, ChargeMode.CUSTOMER_BILLABLE, null));

        assertThat(center.getAiScenePolicy(AiScenes.RECIPE_COPILOT)).isPresent()
                .get().extracting(AiScenePolicy::costBearerType).isEqualTo(CostBearerType.ORG);
        assertThat(center.listAiScenePolicies()).hasSize(1);

        center.removeAiScenePolicy(AiScenes.RECIPE_COPILOT);
        assertThat(center.getAiScenePolicy(AiScenes.RECIPE_COPILOT)).isEmpty();
        assertThat(center.listAiScenePolicies()).isEmpty();
    }

    @Test
    void budgetConfigCanonicalKeyIncludesTenantScopeForOrgAndTenant() {
        String platformKey = AiBudgetConfig.canonicalKey(AiScenes.OPS_DIAGNOSIS,
                CostBearerType.PLATFORM, "ignored-tenant", "platform");
        assertThat(platformKey).isEqualTo("OPS_DIAGNOSIS:PLATFORM:platform");

        AiBudgetConfig orgBudget = new AiBudgetConfig(
                AiBudgetConfig.canonicalKey(AiScenes.RECIPE_COPILOT, CostBearerType.ORG, "t1", "orgA"),
                AiScenes.RECIPE_COPILOT, CostBearerType.ORG, "t1", "orgA",
                100_000L, 50_000_000L, null);
        center.registerAiBudgetConfig(orgBudget);

        assertThat(orgBudget.budgetKey()).isEqualTo("RECIPE_COPILOT:ORG:t1:orgA");
        assertThat(center.getAiBudgetConfig(orgBudget.budgetKey())).contains(orgBudget);
        assertThat(center.listAiBudgetConfigs()).containsExactly(orgBudget);
        assertThat(orgBudget.hasAnyLimit()).isTrue();

        center.removeAiBudgetConfig(orgBudget.budgetKey());
        assertThat(center.getAiBudgetConfig(orgBudget.budgetKey())).isEmpty();
    }

    @Test
    void invalidModelsRejected() {
        assertThatThrownBy(() -> new AiScenePolicy("bad-code",
                CostBearerType.PLATFORM, ChargeMode.PLATFORM_ABSORBED, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AiScenePolicy(AiScenes.OPS_DIAGNOSIS,
                null, ChargeMode.PLATFORM_ABSORBED, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AiBudgetConfig("k", AiScenes.OPS_DIAGNOSIS,
                CostBearerType.PLATFORM, "t", "platform", -1L, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
