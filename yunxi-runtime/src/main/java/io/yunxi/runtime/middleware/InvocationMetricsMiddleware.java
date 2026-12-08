package io.yunxi.runtime.middleware;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.middleware.ModelCallInput;
import io.yunxi.observability.MetricRegistry;
import java.util.function.Function;
import reactor.core.publisher.Flux;

/**
 * 调用量指标中间件（order=90，与原追踪中间件同一层级，追踪交给框架原生 {@code OtelTracingMiddleware}）。
 *
 * <p>职责单一：在 Agent 生命周期的三个扩展点上累加平台级调用计数——
 * <ul>
 *   <li>{@code agent.invocations} —— 每轮 Agent 调用一次</li>
 *   <li>{@code model.calls} —— 每次模型调用一次</li>
 *   <li>{@code tool.calls} —— 每次工具执行批次一次</li>
 * </ul>
 *
 * <p>为什么单独成件：链路追踪（span / 上下文传播）由 AgentScope-Java 框架原生中间件负责；
 * 平台度量仍走 {@link MetricRegistry} 统一汇出。两者职责分离，避免在平台平面重复实现框架已有的追踪能力
 * （命名主权铁律），也不把平台指标塞进框架原生组件。
 *
 * <p>本中间件只计数、不记录 content、不携带推理语义，对全协议统一生效。
 */
public class InvocationMetricsMiddleware implements MiddlewareBase {

    /** 唯一度量入口，生产装配桥接 Micrometer，避免另起指标真相。 */
    private final MetricRegistry metricRegistry;

    /** 基于平台度量注册器构造中间件。 */
    public InvocationMetricsMiddleware(MetricRegistry metricRegistry) {
        this.metricRegistry = metricRegistry;
    }

    /** 返回中间件顺序，固定为 90（与追踪中间件同层级）。 */
    @Override
    public int order() {
        return 90;
    }

    /** Agent 每轮调用累加 agent.invocations 计数。 */
    @Override
    public Flux<AgentEvent> onAgent(
            Agent agent,
            RuntimeContext ctx,
            AgentInput input,
            Function<AgentInput, Flux<AgentEvent>> next) {
        // Agent 每轮回复计一次；追踪 span 已由框架原生中间件负责，此处只记数。
        metricRegistry.incrementCounter("agent.invocations");
        return next.apply(input);
    }

    /** 每次模型调用累加 model.calls 计数（含重试与 failover）。 */
    @Override
    public Flux<AgentEvent> onModelCall(
            Agent agent,
            RuntimeContext ctx,
            ModelCallInput input,
            Function<ModelCallInput, Flux<AgentEvent>> next) {
        // 每次模型调用计一次，含重试与 failover（由 ResilienceMiddleware 单独记录相关指标）。
        metricRegistry.incrementCounter("model.calls");
        return next.apply(input);
    }

    /** 每个工具执行批次累加 tool.calls 计数（非单次工具调用）。 */
    @Override
    public Flux<AgentEvent> onActing(
            Agent agent,
            RuntimeContext ctx,
            ActingInput input,
            Function<ActingInput, Flux<AgentEvent>> next) {
        // 每个工具执行批次计一次（非单次工具调用）；批次大小可结合框架原生追踪的 tool.count 属性观察。
        metricRegistry.incrementCounter("tool.calls");
        return next.apply(input);
    }
}
