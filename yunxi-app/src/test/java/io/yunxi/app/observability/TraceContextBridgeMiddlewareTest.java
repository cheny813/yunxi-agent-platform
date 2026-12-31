package io.yunxi.app.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ModelCallEndEvent;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.tracing.OtelTracingMiddleware;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.yunxi.app.billing.UsageLedgerMiddleware;
import io.yunxi.app.billing.UsageLedgerStore;
import io.yunxi.runtime.tenant.InvocationContext;
import io.yunxi.runtime.tenant.QuotaExceededException;
import io.yunxi.definition.QuotaType;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import reactor.core.publisher.Flux;

/** 追踪桥与 HTTP server span、框架 OtelTracingMiddleware、外层配额错误与账本的贯通测试。 */
class TraceContextBridgeMiddlewareTest {

    @Test
    void invokeAgentIsChildOfHttpServerSpanAndLedgerTraceIdMatches() throws Exception {
        List<SpanData> spans = new CopyOnWriteArrayList<>();
        OpenTelemetry otel = HttpTraceContextFilterTest.sdkWithCapture(spans);
        ActiveHttpSpanRegistry registry = new ActiveHttpSpanRegistry();
        HttpTraceContextFilter httpFilter = new HttpTraceContextFilter(otel, registry);
        TraceContextBridgeMiddleware bridge = new TraceContextBridgeMiddleware(otel, registry, "default");
        OtelTracingMiddleware frameworkOtel = new OtelTracingMiddleware(otel);

        RuntimeContext runtimeCtx = RuntimeContext.builder().build();
        String[] ids = new String[2];
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/conversations");
        MockHttpServletResponse response = new MockHttpServletResponse();

        httpFilter.doFilter(request, response, (req, res) -> {
            String parentTp = (String) req.getAttribute(HttpTraceContextFilter.PARENT_TRACEPARENT_ATTR);
            InvocationContext invocation = new InvocationContext("t1", null, "u1", "app", "ignored",
                    Map.of(InvocationContext.CLAIM_OTEL_TRACEPARENT, parentTp));
            FluxWithContextHolder holder = new FluxWithContextHolder(bridge, frameworkOtel, runtimeCtx, invocation);
            holder.flux.collectList().subscribeOn(reactor.core.scheduler.Schedulers.boundedElastic()).block();
            ids[0] = runtimeCtx.get(TraceIdHolder.class).traceId();
        });

        assertThat(ids[0]).isNotNull();
        SpanData httpSpan = spans.stream()
                .filter(s -> s.getInstrumentationScopeInfo().getName().equals("io.yunxi.http"))
                .findFirst().orElseThrow();
        SpanData agentSpan = spans.stream()
                .filter(s -> s.getAttributes().get(AttributeKey.stringKey("gen_ai.operation.name"))
                        .equals("invoke_agent") || s.getName().startsWith("invoke_agent "))
                .findFirst().orElseThrow();

        assertThat(httpSpan.getTraceId()).isEqualTo(ids[0]);
        assertThat(agentSpan.getTraceId()).isEqualTo(httpSpan.getTraceId());
        assertThat(agentSpan.getParentSpanId()).isEqualTo(httpSpan.getSpanId());
    }

    @Test
    void outerQuotaFailureMarksHttpSpanErrorEvenWhenProtocolSwallowsToHttp200() throws Exception {
        List<SpanData> spans = new CopyOnWriteArrayList<>();
        OpenTelemetry otel = HttpTraceContextFilterTest.sdkWithCapture(spans);
        ActiveHttpSpanRegistry registry = new ActiveHttpSpanRegistry();
        HttpTraceContextFilter httpFilter = new HttpTraceContextFilter(otel, registry);
        TraceContextBridgeMiddleware bridge = new TraceContextBridgeMiddleware(otel, registry, "default");
        RuntimeContext runtimeCtx = RuntimeContext.builder().build();

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/v1/chat/completions");
        MockHttpServletResponse response = new MockHttpServletResponse();
        httpFilter.doFilter(request, response, (req, res) -> {
            // 模拟 TenantQuotaMiddleware(order=100) 抛配额异常 + 协议控制器 onErrorResume 吞成正常完成
            Flux<AgentEvent> inner = Flux.defer(() -> Flux.error(
                    new QuotaExceededException("t1", QuotaType.DAILY_TOKEN, 100L)));
            bridge.onAgent(mock(Agent.class), runtimeCtx, mock(AgentInput.class), i -> inner)
                    .onErrorResume(err -> Flux.empty())
                    .collectList().block();
            ((MockHttpServletResponse) res).setStatus(200);
        });

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(spans).hasSize(1);
        SpanData httpSpan = spans.get(0);
        assertThat(httpSpan.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
        assertThat(httpSpan.getAttributes().get(AttributeKey.stringKey("error.code")))
                .isEqualTo("quota_exceeded");
        assertThat(httpSpan.getAttributes().get(AttributeKey.longKey("http.response.status_code")))
                .isEqualTo(200L);
        assertThat(httpSpan.getEvents()).anyMatch(e -> e.getName().equals("exception"));
    }

    @Test
    void ledgerMiddlewarePrefersTraceIdHolderOverInvocationStringTrace() {
        UsageLedgerStore store = mock(UsageLedgerStore.class);
        UsageLedgerMiddleware middleware = new UsageLedgerMiddleware(store);
        RuntimeContext ctx = mock(RuntimeContext.class);
        Mockito.when(ctx.get(TraceIdHolder.class)).thenReturn(new TraceIdHolder("otel-trace-123"));

        InvocationContext.attach(new InvocationContext("t1", null, "u1", "app", "invocation-trace", Map.of()));
        try {
            AgentInput input = mock(AgentInput.class);
            Mockito.when(input.msgs()).thenReturn(List.of());
            middleware.onAgent(mock(Agent.class), ctx, input,
                    i -> Flux.just(new ModelCallEndEvent("r1", new ChatUsage(5, 3, 0.0))))
                    .collectList().block();
        } finally {
            InvocationContext.clear();
        }

        ArgumentCaptor<io.yunxi.definition.UsageRecord> captor =
                ArgumentCaptor.forClass(io.yunxi.definition.UsageRecord.class);
        Mockito.verify(store).append(captor.capture());
        assertThat(captor.getValue().traceId()).isEqualTo("otel-trace-123");
    }

    private static final class FluxWithContextHolder {
        final Flux<AgentEvent> flux;

        FluxWithContextHolder(TraceContextBridgeMiddleware bridge, OtelTracingMiddleware frameworkOtel,
                RuntimeContext runtimeCtx, InvocationContext invocation) {
            Agent agent = mock(Agent.class);
            Mockito.when(agent.getName()).thenReturn("assistant");
            MiddlewareBase inner = frameworkOtel;
            Flux<AgentEvent> innerFlux = inner.onAgent(agent, runtimeCtx, mock(AgentInput.class),
                    i -> Flux.just(new ModelCallEndEvent("r1", new ChatUsage(2, 1, 0.0))));
            this.flux = InvocationContext.withContext(
                    bridge.onAgent(agent, runtimeCtx, mock(AgentInput.class), i -> innerFlux), invocation);
        }
    }

}
