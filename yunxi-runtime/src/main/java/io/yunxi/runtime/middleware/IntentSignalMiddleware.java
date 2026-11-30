package io.yunxi.runtime.middleware;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.middleware.ModelCallInput;
import io.agentscope.core.model.GenerateOptions;
import java.util.EnumSet;
import java.util.Set;
import java.util.function.Function;
import reactor.core.publisher.Flux;

/**
 * 意图信号透传中间件（无状态，只挂 ON_MODEL_CALL）。
 *
 * <p>职责：把入口意图引擎解析出的标签，从 {@link RuntimeContext} 属性搬到模型调用的
 * {@link GenerateOptions} 里——供按请求选型（AutoModelProvider 经 TaskSignals）消费。
 * 这是横切信号的「搬运」，不改变推理语义：标签缺失或空白时原样放行，规则式选型不受影响。
 *
 * <p>归属：意图信号传递是横切关切，落在运行时平面的中间件中是框架原生扩展点的合法用法；
 * 模型与推理链路零感知。无状态，天然集群安全。
 */
public class IntentSignalMiddleware implements MiddlewareBase {

    /** 入口写入 RuntimeContext 的意图标签属性键，与入口上下文键同名。 */
    public static final String CTX_KEY = "yunxi.intent.label";

    /** 模型调用 options 中的意图信号键，TaskSignals 按此键消费。 */
    public static final String SIGNAL_KEY = "yunxi_user_intent";

    /** 只挂载模型调用扩展点。 */
    @Override
    public Set<ExtensionPoint> activePoints() {
        return EnumSet.of(ExtensionPoint.ON_MODEL_CALL);
    }

    /**
     * 信号搬运：从 ctx 读标签 → 合并进 options → 构造新的 ModelCallInput 传给下游。
     * 合并用框架 GenerateOptions.mergeOptions，保证已有 options 不被覆盖丢失。
     */
    @Override
    public Flux<AgentEvent> onModelCall(
            Agent agent,
            RuntimeContext ctx,
            ModelCallInput input,
            Function<ModelCallInput, Flux<AgentEvent>> next) {
        // 标签来自入口，缺失/空白/无 options 时均无信号可搬，直接放行。
        Object label = ctx == null ? null : ctx.get(CTX_KEY);
        if (!(label instanceof String intent) || intent.isBlank() || input.options() == null) {
            return next.apply(input);
        }
        // 以「信号 + 原 options」合并，信号键冲突时原 options 优先，避免覆盖业务已设参数。
        GenerateOptions merged = GenerateOptions.mergeOptions(
                GenerateOptions.builder().additionalBodyParam(SIGNAL_KEY, intent.strip()).build(),
                input.options());
        return next.apply(new ModelCallInput(
                input.messages(), input.tools(), merged, input.model()));
    }
}
