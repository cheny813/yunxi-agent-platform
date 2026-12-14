package io.yunxi.runtime.middleware;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.middleware.ModelCallInput;
import io.agentscope.core.model.Model;
import io.yunxi.capability.ModelRoutingPolicy;
import io.yunxi.capability.RoutedModel;
import io.yunxi.observability.AuditEvent;
import io.yunxi.observability.AuditSink;
import io.yunxi.observability.MetricRegistry;
import java.util.Map;
import java.util.function.Function;
import reactor.core.publisher.Flux;

/**
 * 韧性中间件（order=200，位于洋葱链<strong>最外层</strong>——框架按 order 降序排列，数值越大越先拦截）。
 *
 * <p>职责：在模型调用与工具执行两个热点施加<strong>集群级</strong>限流与熔断，并在熔断打开时复用
 * {@link ModelRoutingPolicy} 决策兜底模型，闭环「故障转移 / 熔断缺失」内核缺口。
 *
 * <p><strong>架构立场：集群是唯一部署形态。</strong>限流计数与熔断状态的唯一真相在共享后端
 * （{@link ResilienceState}，生产由 Redis 实现），每个实例不再持有进程内 Resilience4j 状态——
 * 否则同一配额被 N 个实例各算一遍、熔断在 A 实例打开而 B 实例继续放行，这在生产集群中必然出错。
 * 因此本类只有一个构造器、一个状态来源，不存在「standalone 兜底」的第二条路径。
 *
 * <p>执行语义：
 * <ul>
 *   <li>限流维度：{@code model:<agent>:<model>} 与 {@code acting:<agent>}，集群内所有实例共享同一计数窗口。</li>
 *   <li>熔断判定：调用前查共享状态；任一实例打开的熔断对全体生效，后续请求快速失败，避免故障下游的重试风暴。</li>
 *   <li>结果回写：成功/失败经 {@link ResilienceState#recordOutcome} 原子更新共享滑动窗口，驱动状态机。</li>
 *   <li>故障转移：熔断打开时由路由策略取兜底模型 id 并落审计；真实模型切换由运行时装配完成，本类不自行换模型。</li>
 * </ul>
 *
 * <p>本中间件只做协议无关的「保护 + 决策」，不持有任何横切语义的第二份真相，天然集群安全。
 */
public class ResilienceMiddleware implements MiddlewareBase {

    /** 度量入口：限流拒绝 / 熔断打开 / 故障转移均计数，不记录内容。 */
    private final MetricRegistry metricRegistry;
    /** 审计汇点：熔断触发故障转移时落一条决策审计。 */
    private final AuditSink auditSink;
    /** 模型路由策略：熔断打开时咨询兜底模型，真实切换由运行时装配完成。 */
    private final ModelRoutingPolicy routingPolicy;
    /** 外部化阈值持有者：限流/熔断参数的单一真相源，管理端热调整经运行期换值生效。 */
    private final ResilienceThresholdsHolder thresholds;
    /** 集群韧性状态：限流计数与熔断状态的唯一真相，构造期必需注入。 */
    private final ResilienceState state;

    /** 基于度量入口、审计汇点、路由策略、阈值持有者与集群状态构造中间件。 */
    public ResilienceMiddleware(
            MetricRegistry metricRegistry,
            AuditSink auditSink,
            ModelRoutingPolicy routingPolicy,
            ResilienceThresholdsHolder thresholds,
            ResilienceState state) {
        this.metricRegistry = metricRegistry;
        this.auditSink = auditSink;
        this.routingPolicy = routingPolicy;
        this.thresholds = thresholds;
        this.state = state;
    }

    /** 返回中间件顺序，固定为 200（洋葱链最外层）。 */
    @Override
    public int order() {
        return 200;
    }

    /**
     * 模型调用保护：先限流、再查集群熔断、执行后回写结果；熔断打开时触发故障转移决策。
     */
    @Override
    public Flux<AgentEvent> onModelCall(
            Agent agent,
            RuntimeContext ctx,
            ModelCallInput input,
            Function<ModelCallInput, Flux<AgentEvent>> next) {
        Model model = input.model();
        String key = "model:" + agent.getName() + ":" + (model == null ? "unknown" : model.getModelName());
        if (!state.acquirePermission(key, thresholds.get().limitForPeriod(), thresholds.get().limitRefreshSeconds())) {
            metricRegistry.incrementCounter("model.call.rate_limited");
            return Flux.error(new RuntimeException("resilience rejected model call: " + key));
        }
        if (state.isCircuitOpen(key)) {
            metricRegistry.incrementCounter("model.call.circuit_open");
            maybeFailover(key, agent, ctx, model == null ? "unknown" : model.getModelName());
            return Flux.error(new RuntimeException("resilience circuit open: " + key));
        }
        return next.apply(input)
                .doOnComplete(() -> recordOutcome(key, true))
                .doOnError(error -> recordOutcome(key, false));
    }

    /**
     * 工具执行保护：与模型调用同构，按 Agent 维度共享限流与熔断状态。
     */
    @Override
    public Flux<AgentEvent> onActing(
            Agent agent,
            RuntimeContext ctx,
            ActingInput input,
            Function<ActingInput, Flux<AgentEvent>> next) {
        String key = "acting:" + agent.getName();
        if (!state.acquirePermission(key, thresholds.get().limitForPeriod(), thresholds.get().limitRefreshSeconds())) {
            metricRegistry.incrementCounter("tool.call.rate_limited");
            return Flux.error(new RuntimeException("resilience rejected tool execution: " + key));
        }
        if (state.isCircuitOpen(key)) {
            metricRegistry.incrementCounter("tool.call.circuit_open");
            maybeFailover(key, agent, ctx, "tool");
            return Flux.error(new RuntimeException("resilience circuit open: " + key));
        }
        return next.apply(input)
                .doOnComplete(() -> recordOutcome(key, true))
                .doOnError(error -> recordOutcome(key, false));
    }

    /** 把一次调用结果写入共享熔断状态机；阈值参数由阈值持有者当前值提供（热调整即生效）。 */
    private void recordOutcome(String key, boolean success) {
        ResilienceThresholds current = thresholds.get();
        state.recordOutcome(key, success,
                current.failureRateThreshold(), current.slidingWindowSize(), current.waitOpenSeconds());
    }

    /**
     * 熔断打开时的故障转移决策：只咨询策略、落指标与审计，不自行切换模型。
     */
    private void maybeFailover(String key, Agent agent, RuntimeContext ctx, String primary) {
        if (routingPolicy == null) {
            return;
        }
        RoutedModel routed = routingPolicy.route(agent.getName(), "", ctx);
        if (routed == null || routed.fallbackModelIds().isEmpty()) {
            return;
        }
        metricRegistry.incrementCounter("model.failover.requested");
        auditSink.emit(new AuditEvent(
                "model.failover",
                ctx == null ? "" : orEmpty(ctx.getUserId()),
                java.time.Instant.now(),
                Map.of(
                        "key", key,
                        "primary", primary,
                        "fallback", routed.fallbackModelIds().get(0))));
    }

    /** null 安全地转空串，避免审计 Map 值出现 null。 */
    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }
}
