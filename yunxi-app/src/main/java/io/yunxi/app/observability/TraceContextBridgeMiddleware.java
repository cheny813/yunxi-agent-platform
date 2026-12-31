package io.yunxi.app.observability;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.propagation.TextMapGetter;
import io.opentelemetry.instrumentation.reactor.v3_1.ContextPropagationOperator;
import io.yunxi.runtime.tenant.InvocationContext;
import io.yunxi.runtime.tenant.QuotaExceededException;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;

/**
 * 运行时追踪上下文桥：把 HTTP server span 的父上下文注入下游 Agent Reactor 订阅链，并在外层观察错误信号。
 *
 * <p>本桥位于业务 ON_AGENT 闸门（准入 150、配额 100）之外、框架 OtelTracingMiddleware（order=1）之外，
 * 只传播父上下文、记录 TraceIdHolder 并把下游执行错误标记到真实根 span，不创建 invoke_agent、不吞改业务事件。</p>
 */
public final class TraceContextBridgeMiddleware implements MiddlewareBase {

    private static final Logger log = LoggerFactory.getLogger(TraceContextBridgeMiddleware.class);

    private final OpenTelemetry openTelemetry;
    private final ActiveHttpSpanRegistry registry;
    private final String defaultTenantId;

    public TraceContextBridgeMiddleware(OpenTelemetry openTelemetry, ActiveHttpSpanRegistry registry,
            String defaultTenantId) {
        this.openTelemetry = openTelemetry;
        this.registry = registry;
        this.defaultTenantId = defaultTenantId == null || defaultTenantId.isBlank()
                ? "default" : defaultTenantId;
    }

    @Override
    public Set<ExtensionPoint> activePoints() {
        return EnumSet.of(ExtensionPoint.ON_AGENT);
    }

    @Override
    public int order() {
        return 300;
    }

    @Override
    public Flux<AgentEvent> onAgent(Agent agent, RuntimeContext ctx, AgentInput input,
            Function<AgentInput, Flux<AgentEvent>> next) {
        return Flux.deferContextual(ctxView -> {
            InvocationContext invocation = ctxView.getOrDefault(
                    InvocationContext.REACTOR_CONTEXT_KEY, InvocationContext.current());
            String parentTp = invocation != null ? invocation.authClaims().get(InvocationContext.CLAIM_OTEL_TRACEPARENT)
                    : null;
            W3CTraceContextPropagator propagator = W3CTraceContextPropagator.getInstance();

            Context parentOtelContext;
            if (parentTp != null && !parentTp.isBlank()) {
                parentOtelContext = extractParent(propagator, parentTp);
            } else {
                parentOtelContext = ContextPropagationOperator.getOpenTelemetryContextFromContextView(
                        ctxView, Context.current());
            }
            String parentSpanId = Span.fromContext(parentOtelContext).getSpanContext().getSpanId();
            Span localParent = parentSpanId == null || parentSpanId.isEmpty()
                    ? null : registry.find(parentSpanId);

            Span ownedRootSpan = null;
            if (localParent != null) {
                parentOtelContext = localParent.storeInContext(parentOtelContext);
            } else if (!Span.fromContext(parentOtelContext).getSpanContext().isValid()) {
                Tracer tracer = openTelemetry.getTracer("io.yunxi.trace");
                String tenant = invocation != null && invocation.tenantId() != null && !invocation.tenantId().isBlank()
                        ? invocation.tenantId() : defaultTenantId;
                String user = invocation != null && invocation.userId() != null ? invocation.userId() : "";
                Span rootSpan = tracer.spanBuilder("yunxi.invocation.root")
                        .setSpanKind(SpanKind.INTERNAL)
                        .setParent(Context.root())
                        .setAttribute("yunxi.tenant_id", tenant)
                        .setAttribute("yunxi.user_id", user)
                        .startSpan();
                parentOtelContext = rootSpan.storeInContext(Context.root());
                ownedRootSpan = rootSpan;
            }

            final Context otelContext = parentOtelContext;
            final Span rootSpanForBridge = ownedRootSpan;
            boolean validTrace = Span.fromContext(otelContext).getSpanContext().isValid();
            String resolvedTraceId = validTrace ? Span.fromContext(otelContext).getSpanContext().getTraceId() : "";
            if (ctx != null && validTrace && !resolvedTraceId.isBlank()) {
                ctx.put(TraceIdHolder.class, new TraceIdHolder(resolvedTraceId));
            }

            Span targetLocalSpan = localParent != null ? localParent : rootSpanForBridge;
            Flux<AgentEvent> downstream;
            try {
                downstream = next.apply(input);
            } catch (RuntimeException e) {
                markRootError(targetLocalSpan, otelContext, e);
                finishOwnedRoot(rootSpanForBridge, false, e);
                return Flux.error(e);
            }

            Flux<AgentEvent> observed = downstream
                    .doOnError(err -> markRootError(targetLocalSpan, otelContext, err))
                    .doOnComplete(() -> {
                        if (rootSpanForBridge != null) {
                            rootSpanForBridge.setStatus(StatusCode.OK);
                        }
                    })
                    .doFinally(signal -> {
                        if (rootSpanForBridge != null && !targetSpanAlreadyEnded(rootSpanForBridge)) {
                            rootSpanForBridge.end();
                        }
                    });

            return ContextPropagationOperator.runWithContext(observed, otelContext);
        });
    }

    private static Context extractParent(W3CTraceContextPropagator propagator, String traceparent) {
        if (traceparent == null || traceparent.isBlank()) {
            return Context.root();
        }
        Map<String, String> carrier = Map.of("traceparent", traceparent);
        return propagator.extract(Context.root(), carrier, new TextMapGetter<Map<String, String>>() {
            @Override
            public Iterable<String> keys(Map<String, String> map) {
                return List.of("traceparent", "tracestate");
            }

            @Override
            public String get(Map<String, String> map, String key) {
                return map.get(key);
            }
        });
    }

    private static void markRootError(Span localTarget, Context otelContext, Throwable error) {
        try {
            String message = rootMessage(error);
            Span target = localTarget != null ? localTarget : Span.fromContext(otelContext);
            if (target == null || target.getSpanContext().isValid() == false) {
                return;
            }
            target.setStatus(StatusCode.ERROR, message);
            target.recordException(error);
            target.setAttribute("error.code", classifyCode(error));
            if (error instanceof QuotaExceededException q) {
                target.setAttribute("quota.type", q.getType().name());
            }
        } catch (RuntimeException e) {
            log.debug("标记根 span 错误失败：{}", e.getMessage());
        }
    }

    private static void finishOwnedRoot(Span rootSpan, boolean ok, Throwable error) {
        if (rootSpan == null || targetSpanAlreadyEnded(rootSpan)) {
            return;
        }
        if (!ok) {
            rootSpan.setStatus(StatusCode.ERROR, error.getMessage() == null ? "error" : error.getMessage());
            rootSpan.recordException(error);
        }
        rootSpan.end();
    }

    private static boolean targetSpanAlreadyEnded(Span span) {
        return span instanceof io.opentelemetry.sdk.trace.ReadableSpan rs && rs.hasEnded();
    }

    private static String rootMessage(Throwable error) {
        Throwable cursor = error;
        String lastNonBlank = error.getMessage();
        while (cursor != null) {
            if (cursor.getMessage() != null && !cursor.getMessage().isBlank()) {
                lastNonBlank = cursor.getMessage();
            }
            if (cursor.getCause() == cursor) {
                break;
            }
            cursor = cursor.getCause();
        }
        return lastNonBlank == null || lastNonBlank.isBlank() ? error.getClass().getSimpleName() : lastNonBlank;
    }

    private static String classifyCode(Throwable error) {
        Throwable cursor = error;
        while (cursor != null) {
            if (cursor instanceof QuotaExceededException) {
                return "quota_exceeded";
            }
            String name = cursor.getClass().getSimpleName();
            if ("TenantNotServiceableException".equals(name)) {
                return "tenant_not_serviceable";
            }
            if ("ApplicationNotServiceableException".equals(name)) {
                return "application_not_serviceable";
            }
            if ("NoSuchAgentException".equals(name)) {
                return "no_agent";
            }
            if ("AiBudgetExceededException".equals(name)) {
                return "ai_budget_exceeded";
            }
            if (cursor.getCause() == cursor) {
                break;
            }
            cursor = cursor.getCause();
        }
        return "execution_error";
    }
}
