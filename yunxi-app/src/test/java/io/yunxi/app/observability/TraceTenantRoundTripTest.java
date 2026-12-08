package io.yunxi.app.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.yunxi.observability.InMemoryTraceStore;
import io.yunxi.observability.TraceQuery;
import io.yunxi.observability.TraceRecord;
import io.yunxi.observability.TraceStore;
import io.yunxi.runtime.tenant.InvocationContext;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * 轨迹按租户可查的端到端验证：span 在「身份经 Reactor 上下文跨线程传播」的订阅链内结束，
 * 经出口装饰器补齐租户维度后写入存储，再按租户查询命中。
 *
 * <p>生产形状的三要素在此同构：① 存储出口经 {@link TenantEnrichingTraceStore} 装饰（生产装配形状）；
 * ② 顶层 {@code invoke_agent} span 在订阅链的工作线程内结束（框架中间件在 Agent 执行链内建 span）；
 * ③ 管理面查询强制按租户过滤。三者任一断裂，管理面都会出现「跑过调用却查不到轨迹」。</p>
 */
class TraceTenantRoundTripTest {

    private static final AttributeKey<String> OP_NAME = AttributeKey.stringKey("gen_ai.operation.name");

    /** 工作线程结束 span 后再把结果交给主线程，保证跨线程切换真实发生。 */
    private final CountDownLatch spanEnded = new CountDownLatch(1);

    @Test
    void agentTurnInsideIdentityBoundChainIsQueryableByTenant() throws Exception {
        TraceStore store = new TenantEnrichingTraceStore(new InMemoryTraceStore(), "default");
        SdkTracerProvider provider = SdkTracerProvider.builder()
                .addSpanProcessor(new TraceStoreSpanProcessor(store)).build();
        OpenTelemetry otel = OpenTelemetrySdk.builder().setTracerProvider(provider).build();
        try {
            InvocationContext identity =
                    new InvocationContext("tenant-a", null, "user-1", "app-1", null, null);
            // 订阅链切到独立工作线程执行（与生产 boundedElastic 同族），span 在该线程内结束。
            Flux.defer(() -> {
                Tracer tracer = otel.getTracer("io.agentscope");
                Span span = tracer.spanBuilder("invoke_agent example")
                        .setAttribute(OP_NAME, "invoke_agent")
                        .startSpan();
                try (Scope ignored = span.makeCurrent()) {
                    Span child = tracer.spanBuilder("chat model-a")
                            .setAttribute(OP_NAME, "chat")
                            .startSpan();
                    child.end();
                } finally {
                    span.end();
                    spanEnded.countDown();
                }
                return Mono.just("done");
            })
                    .subscribeOn(Schedulers.newBoundedElastic(2, 10, "trace-roundtrip"))
                    .transform(chain -> InvocationContext.withContext(chain, identity))
                    .blockLast();

            assertEquals(true, spanEnded.await(5, TimeUnit.SECONDS), "span 未在工作线程内结束");
            List<TraceRecord> records = store.query(
                    new TraceQuery("tenant-a", null, null, null, null, 0, 50));
            assertEquals(1, records.size(), "轨迹应落库且租户维度可查");
            assertEquals("tenant-a", records.get(0).tenantId());
        } finally {
            provider.close();
            InvocationContext.clear();
        }
    }
}
