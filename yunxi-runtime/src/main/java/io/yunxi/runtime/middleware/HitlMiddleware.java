package io.yunxi.runtime.middleware;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ExternalExecutionResultEvent;
import io.agentscope.core.event.RequireExternalExecutionEvent;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.yunxi.observability.AuditEvent;
import io.yunxi.observability.AuditSink;
import io.yunxi.observability.MetricRegistry;
import java.time.Instant;
import java.util.Map;
import java.util.function.Function;
import reactor.core.publisher.Flux;

/**
 * 人机协同（HITL）可观测中间件（order=95）。
 *
 * <p>职责（仅observe，不参与控制流）：在工具执行阶段观测框架发出的两类 HITL 事件——
 * {@link RequireExternalExecutionEvent}（工具挂起等待人工确认）与
 * {@link ExternalExecutionResultEvent}（人工结果回填、框架续跑）——落审计与计数。
 *
 * <p>关键归属澄清：HITL 的<strong>状态真相在框架</strong>——replyId 由 AgentScope-Java 写入 AgentState
 * 的 assistant 消息元数据（{@code ReActAgent.persistPendingRequestReplyId}），下一轮调用从会话状态恢复并配对回填
 * （{@code resolvePendingRequestReplyId}），经共享 AgentStateStore 天然跨实例。
 * 本中间件<strong>不持有</strong>任何 pending 登记表，也不向事件流注入结果——那会制造与框架会话状态冲突的第二份真相，
 * 且在集群下必然路由错实例。它只做协议无关的事件观测，因此天然集群安全。
 */
public class HitlMiddleware implements MiddlewareBase {

    /** 审计汇点：挂起与回填各落一条结构化事件，不记录工具参数正文。 */
    private final AuditSink auditSink;
    /** 度量入口：仅计数回填完成数（hitl.resolved）。 */
    private final MetricRegistry metricRegistry;

    /** 基于审计汇点与度量入口构造中间件。 */
    public HitlMiddleware(AuditSink auditSink, MetricRegistry metricRegistry) {
        this.auditSink = auditSink;
        this.metricRegistry = metricRegistry;
    }

    /** 洋葱链层级：95，框架按 order 降序排列（外→内）：在租户配额（100）之内、指标（90）之外。 */
    @Override
    public int order() {
        return 95;
    }

    /**
     * 只观测工具执行阶段的事件流，不改事件、不阻断调用：每个事件交给 {@link #observe} 判定是否 HITL 事件。
     */
    @Override
    public Flux<AgentEvent> onActing(
            Agent agent,
            RuntimeContext ctx,
            ActingInput input,
            Function<ActingInput, Flux<AgentEvent>> next) {
        return next.apply(input)
                .doOnNext(event -> observe(event, agent, ctx));
    }

    /**
     * HITL 事件判定与可观测落盘：挂起事件落 hitl.require 审计，回填事件计 hitl.resolved 并落 hitl.result 审计。
     * 注意这里只观察不做配对——replyId 的持久化与配对是框架 AgentState 的职责。
     */
    private void observe(AgentEvent event, Agent agent, RuntimeContext ctx) {
        if (event instanceof RequireExternalExecutionEvent require) {
            auditSink.emit(new AuditEvent(
                    "hitl.require",
                    ctx == null ? "" : orEmpty(ctx.getUserId()),
                    Instant.now(),
                    Map.of(
                            "agentId", agent.getName(),
                            "replyId", require.getReplyId(),
                            "toolCount", String.valueOf(require.getToolCalls().size()))));
        } else if (event instanceof ExternalExecutionResultEvent result) {
            metricRegistry.incrementCounter("hitl.resolved");
            auditSink.emit(new AuditEvent(
                    "hitl.result",
                    ctx == null ? "" : orEmpty(ctx.getUserId()),
                    Instant.now(),
                    Map.of(
                            "agentId", agent.getName(),
                            "replyId", result.getReplyId(),
                            "resultCount", String.valueOf(result.getToolResults().size()))));
        }
    }

    /** null 安全地转空串。 */
    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }
}
