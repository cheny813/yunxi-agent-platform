package io.yunxi.capability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * 租户级模型绑定的逐调用路由契约：绑定优先（route() 内解析，命中即整路由采用绑定模型）；
 * 未绑定 / 空租户 / 解析器缺位时回落既有 yml 静态路由语义（零行为变化）。
 */
class ModelBindingRoutingTest {

    /** 租户绑定解析器桩：按绑定与否返回绑定模型的框架 id 或 empty。 */
    private static TenantModelResolver resolverOf(boolean bound) {
        return () -> bound ? Optional.of("yunxi-model:premium@openai:qwen-max") : Optional.empty();
    }

    private static ModelProperties properties() {
        ModelProperties props = new ModelProperties();
        ModelEntry flash = new ModelEntry();
        flash.setProvider("openai");
        flash.setModel("qwen3.8-flash");
        flash.setType("llm");
        flash.setCostTier("cheap");
        ModelEntry premium = new ModelEntry();
        premium.setProvider("openai");
        premium.setModel("qwen-max");
        premium.setType("llm");
        premium.setCostTier("premium");
        props.setCatalog(Map.of("flash", flash, "premium", premium));
        AgentRoute route = new AgentRoute();
        route.setPrimary("flash");
        props.getRouting().put("agent-a", route);
        return props;
    }

    @Test
    void boundTenant_routeResolvesToBoundModel() {
        ConfigurableModelRoutingPolicy policy = new ConfigurableModelRoutingPolicy(
                properties(), new RuleBasedFineRankingScorer(), resolverOf(true));

        RoutedModel routed = policy.route("agent-a", null, null);
        assertEquals("yunxi-model:premium@openai:qwen-max", routed.primaryModelId(),
                "绑定租户解析到绑定模型（绑定优先）");
        assertTrue(routed.fallbackModelIds().isEmpty());
    }

    @Test
    void unboundTenant_fallsBackToStaticRouting() {
        ConfigurableModelRoutingPolicy policy = new ConfigurableModelRoutingPolicy(
                properties(), new RuleBasedFineRankingScorer(), resolverOf(false));

        RoutedModel routed = policy.route("agent-a", null, null);
        assertEquals("openai:qwen3.8-flash", routed.primaryModelId(),
                "未绑定租户回落 yml 静态路由（零行为变化）");
    }

    @Test
    void withoutResolver_zeroBehaviorChange() {
        ConfigurableModelRoutingPolicy policy = new ConfigurableModelRoutingPolicy(properties());

        assertEquals("openai:qwen3.8-flash", policy.route("agent-a", null, null).primaryModelId(),
                "未注入解析器时行为与现状完全一致");
    }
}
