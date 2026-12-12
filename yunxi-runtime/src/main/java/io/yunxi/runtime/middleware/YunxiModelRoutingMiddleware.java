package io.yunxi.runtime.middleware;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.middleware.ModelCallInput;
import io.agentscope.core.model.Model;
import io.yunxi.capability.ConfigurableModelRoutingPolicy;
import io.yunxi.capability.RoutedModel;
import io.yunxi.capability.TaskSignals;
import io.yunxi.runtime.FailoverModelProvider;
import io.yunxi.runtime.ModelFactory;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import reactor.core.publisher.Flux;

/**
 * 逐调用模型路由中间件：在 run 入口产生 yunxi 模型决策，在每次模型调用时按该决策替换
 * {@link ModelCallInput#model()}。模型真相仍在 models.yml 与路由策略，框架只执行决策。
 */
public final class YunxiModelRoutingMiddleware implements MiddlewareBase {

    private final String agentId;
    private final ConfigurableModelRoutingPolicy policy;
    private final ModelFactory modelFactory;

    public YunxiModelRoutingMiddleware(
            String agentId, ConfigurableModelRoutingPolicy policy, ModelFactory modelFactory) {
        this.agentId = agentId;
        this.policy = policy;
        this.modelFactory = modelFactory;
    }

    @Override
    public Set<ExtensionPoint> activePoints() {
        return EnumSet.of(ExtensionPoint.ON_AGENT, ExtensionPoint.ON_MODEL_CALL);
    }

    /** 低于 IntentSignalMiddleware，确保 onModelCall 看到的 options 已带意图信号。 */
    @Override
    public int order() {
        return 0;
    }

    @Override
    public Flux<AgentEvent> onAgent(
            Agent agent,
            RuntimeContext ctx,
            AgentInput input,
            Function<AgentInput, Flux<AgentEvent>> next) {
        return Flux.defer(() -> {
            if (ctx != null) {
                String intent = readIntent(ctx);
                TaskSignals base = TaskSignals.from(input.msgs(), List.of(), null);
                TaskSignals signals = new TaskSignals(
                        base.mediaType(), base.estimatedTokens(), base.toolHeavy(),
                        intent != null ? intent : base.userIntent());
                RoutedModel routed = policy.route(agentId, intent, ctx);
                if (routed.auto()) {
                    routed = policy.resolveAuto(agentId, signals);
                }
                ctx.put(YunxiModelDecision.class, new YunxiModelDecision(
                        routed.primaryModelId(), routed.fallbackModelIds(), intent,
                        routed.auto() ? "auto" : "configured"));
            }
            return next.apply(input);
        });
    }

    /** 按上下文中的逐调用模型决策替换模型实例，无决策时透传原调用。 */
    @Override
    public Flux<AgentEvent> onModelCall(
            Agent agent,
            RuntimeContext ctx,
            ModelCallInput input,
            Function<ModelCallInput, Flux<AgentEvent>> next) {
        YunxiModelDecision decision = ctx == null ? null : ctx.get(YunxiModelDecision.class);
        if (decision == null || decision.primaryModelId() == null || decision.primaryModelId().isBlank()) {
            return next.apply(input);
        }
        Model primary = modelFactory.create(decision.primaryModelId());
        if (primary == null) {
            return Flux.error(new IllegalStateException(
                    "逐调用模型选择无法解析 modelId=" + decision.primaryModelId()
                            + "（agent=" + agentId + "）"));
        }
        List<Model> fallbacks = new ArrayList<>();
        for (String id : decision.fallbackModelIds()) {
            Model fallback = modelFactory.create(id);
            if (fallback != null) {
                fallbacks.add(fallback);
            }
        }
        Model selected = fallbacks.isEmpty() ? primary : FailoverModelProvider.of(primary, fallbacks);
        return next.apply(new ModelCallInput(input.messages(), input.tools(), input.options(), selected));
    }

    /** 从调用上下文读取意图信号，空白值按无意图处理。 */
    private static String readIntent(RuntimeContext ctx) {
        Object value = ctx.get(IntentSignalMiddleware.CTX_KEY);
        return value instanceof String text && !text.isBlank() ? text.strip() : null;
    }
}
