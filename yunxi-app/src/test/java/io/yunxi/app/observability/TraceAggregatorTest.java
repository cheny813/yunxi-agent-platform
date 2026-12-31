package io.yunxi.app.observability;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.context.Scope;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.yunxi.observability.InMemoryTraceStore;
import io.yunxi.observability.TraceRecord;
import io.yunxi.runtime.tenant.InvocationContext;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** TraceAggregator 多来源合并、异常事件保留、去重与归属稳定测试。 */
class TraceAggregatorTest {

    @Test
    void httpFrameworkAndLateBrowserSpansMergeWithoutLossAndKeepOwnership() throws Exception {
        InMemoryTraceStore store = new InMemoryTraceStore();
        // 默认 quiet=0 同步落盘，便于确定性断言；生产用异步防抖
        TraceAggregator aggregator = new TraceAggregator(store, 0L, 60_000L, "default", "yunxi-platform");
        SdkTracerProvider provider = SdkTracerProvider.builder()
                .addSpanProcessor(new TraceStoreSpanProcessor(aggregator))
                .build();
        OpenTelemetry otel = OpenTelemetrySdk.builder().setTracerProvider(provider).build();
        String traceId;

        try {
            TraceContextBridgeMiddleware bridge = new TraceContextBridgeMiddleware(otel,
                    new ActiveHttpSpanRegistry(), "default");
            HttpTraceContextFilter httpFilter = new HttpTraceContextFilter(otel,
                    new ActiveHttpSpanRegistry());
            // 使用共享 registry 使桥能标记 HTTP span
            ActiveHttpSpanRegistry sharedRegistry = new ActiveHttpSpanRegistry();
            httpFilter = new HttpTraceContextFilter(otel, sharedRegistry);
            bridge = new TraceContextBridgeMiddleware(otel, sharedRegistry, "default");

            TraceContextBridgeMiddleware finalBridge = bridge;
            HttpTraceContextFilter finalHttpFilter = httpFilter;
            finalHttpFilter.doFilter(
                    new org.springframework.mock.web.MockHttpServletRequest("POST", "/api/conversations"),
                    new org.springframework.mock.web.MockHttpServletResponse(),
                    (req, res) -> {
                        req.setAttribute("yunxi.tenantId", "tenant-biz");
                        String tp = (String) req.getAttribute(HttpTraceContextFilter.PARENT_TRACEPARENT_ATTR);
                        InvocationContext invocation = new InvocationContext("tenant-biz", null, "u1", "app",
                                "ignored", Map.of(InvocationContext.CLAIM_OTEL_TRACEPARENT, tp));
                        InvocationContext.withContext(
                                finalBridge.onAgent(org.mockito.Mockito.mock(
                                        io.agentscope.core.agent.Agent.class),
                                        io.agentscope.core.agent.RuntimeContext.builder().build(),
                                        org.mockito.Mockito.mock(io.agentscope.core.middleware.AgentInput.class),
                                        i -> reactor.core.publisher.Flux.defer(() -> {
                                            startInvokeAndTool(otel);
                                            return reactor.core.publisher.Flux.just(
                                                    new io.agentscope.core.event.ModelCallEndEvent("r1",
                                                            new io.agentscope.core.model.ChatUsage(2, 1, 0.0)));
                                        })),
                                invocation).collectList().block();
                    });
        } finally {
            provider.close();
        }

        // 取已写入的业务 HTTP trace
        TraceRecord bizRecord = store.query(new io.yunxi.observability.TraceQuery(
                "tenant-biz", null, null, null, null, 0, 10)).stream().findFirst()
                .map(s -> store.read(s.traceId())).orElse(null);
        assertThat(bizRecord).as("业务调用轨迹已落库且按业务租户归属").isNotNull();
        traceId = bizRecord.traceId();

        // 清除 ThreadLocal 后从另一上下文上报迟到浏览器 span（模拟防抖/定时线程）
        InvocationContext.clear();
        Map<String, Object> browserSpan = kvMap("traceId", traceId, "spanId", "bbbbbbbbbbbbbbbb",
                "parentSpanId", "", "name", "vue.component.error", "status", "ERROR",
                "statusDescription", "TypeError: boom", "startEpochNanos", 1L, "endEpochNanos", 2L,
                "source", "browser", "instrumentation", "yunxi-admin-web",
                "attributes", Map.of(), "events", List.of(Map.of("name", "exception", "epochNanos", 2L,
                        "attributes", Map.of("exception.type", "TypeError", "exception.message", "boom"))));
        aggregator.ingestExternalSpans("wrong-tenant-should-not-win", "admin-reporter", List.of(browserSpan));
        // 同 spanId 重复上报幂等去重
        aggregator.ingestExternalSpans("wrong-tenant-should-not-win", "admin-reporter", List.of(browserSpan));

        TraceRecord merged = store.read(traceId);
        assertThat(merged.tenantId()).isEqualTo("tenant-biz");
        assertThat(merged.spans()).filteredOn(s -> "bbbbbbbbbbbbbbbb".equals(s.get("spanId"))).hasSize(1);
        assertThat(merged.spans().size()).isGreaterThanOrEqualTo(4);
        // 触发概要重算后列表概要包含浏览器异常计数
        var summary = store.query(new io.yunxi.observability.TraceQuery(traceIdTenant(bizRecord), null, null,
                null, null, 0, 10)).get(0);
        assertThat(summary.errorCount()).isGreaterThanOrEqualTo(1);
    }

    private static Map<String, Object> kvMap(Object... kv) {
        Map<String, Object> map = new java.util.LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            map.put((String) kv[i], kv[i + 1]);
        }
        return map;
    }

    private static String traceIdTenant(TraceRecord record) {
        return record.tenantId();
    }

    private static io.opentelemetry.context.Context startInvokeAndTool(OpenTelemetry otel) {
        io.opentelemetry.api.trace.Tracer tracer = otel.getTracer("io.agentscope");
        Span root = tracer.spanBuilder("invoke_agent assistant")
                .setAttribute("gen_ai.operation.name", "invoke_agent").startSpan();
        try (Scope scope = root.makeCurrent()) {
            Span child = tracer.spanBuilder("execute_tool tool-x")
                    .setAttribute("gen_ai.operation.name", "execute_tool").startSpan();
            child.end();
        } finally {
            root.end();
        }
        return io.opentelemetry.context.Context.current();
    }

    @Test
    void coldLateBrowserIngestMergesWithPersistedSpansInsteadOfOverwriting() {
        InMemoryTraceStore store = new InMemoryTraceStore();
        String traceId = "c".repeat(32);
        store.record(new TraceRecord(traceId, "u1", "t1", "s1", Instant.now(), List.of(
                Map.of("spanId", "1111111111111111", "name", "http.server POST", "status", "ERROR",
                        "instrumentation", "io.yunxi.http", "source", "http",
                        "startEpochNanos", 100L, "endEpochNanos", 200L))));

        // 全新聚合器（无内存缓冲，模拟 TTL 淘汰后或另一实例冷合并）
        TraceAggregator coldAggregator = new TraceAggregator(store, 0L, 60_000L, "default", "yunxi-platform");
        coldAggregator.ingestExternalSpans("t1", "admin", List.of(kvMap(
                "traceId", traceId, "spanId", "2222222222222222", "parentSpanId", "",
                "name", "window.error", "status", "ERROR", "statusDescription", "script error",
                "startEpochNanos", 150L, "endEpochNanos", 180L, "source", "browser",
                "instrumentation", "yunxi-admin-web", "attributes", Map.of(), "events", List.of())));

        TraceRecord merged = store.read(traceId);
        assertThat(merged.spans()).hasSize(2);
        assertThat(merged.tenantId()).isEqualTo("t1");
        var summary = store.query(new io.yunxi.observability.TraceQuery("t1", null, null,
                null, null, 0, 10)).get(0);
        assertThat(summary.status()).isEqualTo("ERROR");
        assertThat(summary.errorCount()).isEqualTo(2);
    }

    @Test
    void ttlEvictionFlushesBufferedSpansAndLateRootAfterEvictionMergesDbUnionAndKeepsTenant() {
        InMemoryTraceStore store = new InMemoryTraceStore();
        TraceAggregator aggregator = new TraceAggregator(store, 60_000L, 60_000L, "default", "yunxi-platform");

        OpenTelemetry otel = sdkOtelWithAggregator(aggregator);
        io.opentelemetry.api.trace.Tracer agentTracer = otel.getTracer("io.agentscope");
        io.opentelemetry.api.trace.Tracer httpTracer = otel.getTracer("io.yunxi.http");

        // 慢调用期间先结束的子 span 先进内存缓冲（未触发首刷）
        io.opentelemetry.api.trace.Span child = agentTracer.spanBuilder("chat slow")
                .setAttribute("gen_ai.operation.name", "chat")
                .setAttribute("yunxi.tenant_id", "tenant-t1")
                .startSpan();
        child.end();
        String childSpanId = child.getSpanContext().getSpanId();
        String realTraceId = child.getSpanContext().getTraceId();
        assertThat(store.read(realTraceId)).isNull();

        // 模拟超过 TTL：淘汰时把缓冲子 span 落盘，随后根 span 结束时再从 DB 并集合并
        aggregator.evictExpiredStatesAt(System.currentTimeMillis() + 120_000L);
        assertThat(store.read(realTraceId)).isNotNull();
        assertThat(store.read(realTraceId).tenantId()).isEqualTo("tenant-t1");

        // 迟到的根/HTTP span 不带 tenant_id 属性（TTL 后 ThreadLocal 无身份），必须保留 DB 原 tenantId 且合并子 span
        io.opentelemetry.context.Context parentCtx = child.getSpanContext()
                .isValid() ? io.opentelemetry.api.trace.Span.wrap(child.getSpanContext()).storeInContext(io.opentelemetry.context.Context.root())
                : io.opentelemetry.context.Context.root();
        Span httpRoot = httpTracer.spanBuilder("http.server GET").setParent(parentCtx).startSpan();
        httpRoot.end();
        String rootSpanId = httpRoot.getSpanContext().getSpanId();

        aggregator.evictExpiredStatesAt(System.currentTimeMillis() + 240_000L);
        TraceRecord merged = store.read(realTraceId);
        assertThat(merged.tenantId()).isEqualTo("tenant-t1");
        assertThat(merged.spans()).extracting(m -> String.valueOf(m.get("spanId")))
                .contains(childSpanId, rootSpanId);
    }

    private static OpenTelemetry sdkOtelWithAggregator(TraceAggregator aggregator) {
        SdkTracerProvider provider = SdkTracerProvider.builder()
                .addSpanProcessor(new TraceStoreSpanProcessor(aggregator)).build();
        return OpenTelemetrySdk.builder().setTracerProvider(provider).build();
    }
}
