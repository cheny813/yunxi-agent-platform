package io.yunxi.app.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.yunxi.observability.InMemoryTraceStore;
import io.yunxi.observability.TraceRecord;
import io.yunxi.runtime.tenant.InvocationContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * {@link TraceStoreSpanProcessor} 行为测试：以真实 OpenTelemetry SDK 驱动，
 * 验证「框架 span 结束 → 聚合轨迹写入 TraceStore」的桥接契约。
 *
 * <p>纯单元测试：进程内 SDK + 内存轨迹存储，无外部依赖。</p>
 */
class TraceStoreSpanProcessorTest {

    private final InMemoryTraceStore store = new InMemoryTraceStore();
    private final SdkTracerProvider provider =
            SdkTracerProvider.builder().addSpanProcessor(new TraceStoreSpanProcessor(store, 0L)).build();
    private final OpenTelemetry otel = OpenTelemetrySdk.builder().setTracerProvider(provider).build();

    @AfterEach
    void tearDown() {
        provider.close();
        InvocationContext.clear();
    }

    private static final AttributeKey<String> OP_NAME = AttributeKey.stringKey("gen_ai.operation.name");

    /** 一次完整轮次：invoke_agent 顶层 span 结束时聚合整条轨迹（含子 span）写入存储。 */
    @Test
    void agentTurnFlushesAggregatedTraceRecord() {
        InvocationContext.attach(new InvocationContext("tenant-a", null, "user-1", "app-1", "trace-x", null));
        Tracer tracer = otel.getTracer("io.agentscope");
        Span parent = tracer.spanBuilder("invoke_agent example")
                .setAttribute(OP_NAME, "invoke_agent")
                .startSpan();
        try (Scope ignored = parent.makeCurrent()) {
            Span child = tracer.spanBuilder("chat model-a")
                    .setAttribute(OP_NAME, "chat")
                    .startSpan();
            child.setAttribute(AttributeKey.longKey("gen_ai.usage.input_tokens"), 12L);
            child.end();
        } finally {
            parent.end();
        }

        TraceRecord record = store.read(parent.getSpanContext().getTraceId());
        assertEquals(parent.getSpanContext().getTraceId(), record.traceId());
        assertEquals("user-1", record.userId());
        // 同步 onEnd 捕获已恢复的 InvocationContext 租户归属，后续 flush 不依赖 ThreadLocal。
        assertEquals("tenant-a", record.tenantId());
        assertEquals(2, record.spans().size());
    }

    /** 非框架 instrumentation 的 span 不进轨迹存储（只采集 io.agentscope 埋点）。 */
    @Test
    void nonFrameworkSpansAreIgnored() {
        Tracer tracer = otel.getTracer("some.other.library");
        Span span = tracer.spanBuilder("invoke_agent fake")
                .setAttribute(OP_NAME, "invoke_agent")
                .startSpan();
        span.end();
        assertNull(store.read(span.getSpanContext().getTraceId()));
    }

    /** 无顶层 invoke_agent 的孤儿子 span 丢弃，不产生无归属轨迹，也不驻留缓冲。 */
    @Test
    void orphanChildSpanIsDropped() {
        InvocationContext.attach(new InvocationContext("tenant-a", null, "user-1", "app-1", "trace-x", null));
        Tracer tracer = otel.getTracer("io.agentscope");
        Span child = tracer.spanBuilder("chat model-a")
                .setAttribute(OP_NAME, "chat")
                .startSpan();
        child.end();
        assertNull(store.read(child.getSpanContext().getTraceId()));
    }

    /** 根 span 结束后再到的迟到子 span 合并进同一轨迹全量快照，不丢弃也不重复计数。 */
    @Test
    void lateChildAfterFlushIsMergedIntoSameTrace() {
        Tracer tracer = otel.getTracer("io.agentscope");
        Span parent = tracer.spanBuilder("invoke_agent example")
                .setAttribute(OP_NAME, "invoke_agent")
                .startSpan();
        parent.end();
        try (Scope ignored = parent.makeCurrent()) {
            Span lateChild = tracer.spanBuilder("chat model-a")
                    .setAttribute(OP_NAME, "chat")
                    .startSpan();
            lateChild.end();
        }
        TraceRecord record = store.read(parent.getSpanContext().getTraceId());
        assertEquals(2, record.spans().size());
    }
}
