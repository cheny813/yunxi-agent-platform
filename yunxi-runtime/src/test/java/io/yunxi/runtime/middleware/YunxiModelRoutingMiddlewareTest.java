package io.yunxi.runtime.middleware;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.ModelCallInput;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.yunxi.capability.ConfigurableModelRoutingPolicy;
import io.yunxi.capability.RoutedModel;
import io.yunxi.capability.TaskSignals;
import io.yunxi.runtime.ModelFactory;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

class YunxiModelRoutingMiddlewareTest {

    private final Agent agent = mock(Agent.class);
    private final ConfigurableModelRoutingPolicy policy = mock(ConfigurableModelRoutingPolicy.class);
    private final ModelFactory modelFactory = mock(ModelFactory.class);
    private final Model configuredModel = mock(Model.class, "configured");
    private final Model primaryModel = mock(Model.class, "primary");
    private final Model fallbackModel = mock(Model.class, "fallback");

    @Test
    void onAgentStoresDecisionAndOnModelCallReplacesModelWithoutPinningModelClass() {
        autoRoute("agent-a", "model-a", "model-b");
        RuntimeContext ctx = RuntimeContext.empty();

        new YunxiModelRoutingMiddleware("agent-a", policy, modelFactory)
                .onAgent(agent, ctx, new AgentInput(List.of()), input -> Flux.empty())
                .blockLast();

        YunxiModelDecision decision = ctx.get(YunxiModelDecision.class);
        assertNotNull(decision);
        assertEquals("model-a", decision.primaryModelId());
        assertEquals(List.of("model-b"), decision.fallbackModelIds());
        assertNull(ctx.get(Model.class), "模型选择不得入口 pin 到 Model.class");

        ModelCallInput observed = invokeAndCapture(ctx, new ModelCallInput(List.of(), List.of(),
                GenerateOptions.builder().build(), configuredModel));

        assertNotSame(configuredModel, observed.model());
    }

    @Test
    void decisionsArePerInvocation() {
        autoRoute("agent-a", "model-a", "model-b");
        RuntimeContext first = RuntimeContext.empty();
        RuntimeContext second = RuntimeContext.empty();
        YunxiModelRoutingMiddleware middleware =
                new YunxiModelRoutingMiddleware("agent-a", policy, modelFactory);

        middleware.onAgent(agent, first, new AgentInput(List.of()), input -> Flux.empty()).blockLast();
        when(policy.resolveAuto(eq("agent-a"), any(TaskSignals.class)))
                .thenReturn(new RoutedModel("model-b", List.of(), false));
        middleware.onAgent(agent, second, new AgentInput(List.of()), input -> Flux.empty()).blockLast();

        assertEquals("model-a", first.get(YunxiModelDecision.class).primaryModelId());
        assertEquals("model-b", second.get(YunxiModelDecision.class).primaryModelId());
    }

    private void autoRoute(String agentId, String primary, String fallback) {
        when(policy.route(eq(agentId), any(), any(RuntimeContext.class)))
                .thenReturn(new RoutedModel(null, List.of(), true));
        when(policy.resolveAuto(eq(agentId), any(TaskSignals.class)))
                .thenReturn(new RoutedModel(primary, List.of(fallback), false));
        when(modelFactory.create(primary)).thenReturn(primaryModel);
        when(modelFactory.create(fallback)).thenReturn(fallbackModel);
    }

    private ModelCallInput invokeAndCapture(RuntimeContext ctx, ModelCallInput input) {
        ModelCallInput[] observed = new ModelCallInput[1];
        Function<ModelCallInput, Flux<AgentEvent>> next = captured -> {
            observed[0] = captured;
            return Flux.empty();
        };
        new YunxiModelRoutingMiddleware("agent-a", policy, modelFactory)
                .onModelCall(agent, ctx, input, next)
                .blockLast();
        return observed[0];
    }
}
