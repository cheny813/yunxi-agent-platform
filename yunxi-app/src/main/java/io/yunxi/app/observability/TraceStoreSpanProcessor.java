package io.yunxi.app.observability;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.yunxi.observability.TraceRecord;
import io.yunxi.observability.TraceStore;
import io.yunxi.runtime.tenant.InvocationContext;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 轨迹采集桥：把框架 OtelTracingMiddleware 经 OpenTelemetry SDK 产生的 span 落入 {@link TraceStore}。
 *
 * <p>span 的唯一产生者是框架追踪中间件；本处理器只是 SDK 管线上的下游消费者，不重复产生埋点。
 * 挂载为同步处理器（不经过 BatchSpanProcessor），onEnd 在 span 产生线程执行，
 * 可读到 {@link InvocationContext} 的入站身份；用户标识取自当前身份，租户维度传空值，
 * 由 {@link TenantEnrichingTraceStore} 出口装饰器统一补齐。</p>
 *
 * <p>聚合语义：一次 Agent 轮次对应一个顶层 {@code invoke_agent} span（框架命名约定），
 * 其结束时刻代表该轮次终态——此时把缓冲中同 traceId 的全部子 span（chat / execute_tool）
 * 聚合为一条 {@link TraceRecord} 写入存储；无顶层缓冲的孤儿子 span 丢弃，顶层 flush 后
 * 迟到的子 span 不复活轨迹。活跃 trace 缓冲有界，防止未终结 trace 驻留内存。</p>
 */
public final class TraceStoreSpanProcessor implements SpanProcessor {

    /** 框架追踪中间件的 instrumentation 名称，只采集该来源的 span。 */
    private static final String FRAMEWORK_INSTRUMENTATION = "io.agentscope";

    /** 框架 span 上标记操作类型的属性键（invoke_agent / chat / execute_tool）。 */
    private static final AttributeKey<String> OPERATION_NAME = AttributeKey.stringKey("gen_ai.operation.name");

    /** 顶层操作类型：一次 Agent 轮次的边界标记。 */
    private static final String OPERATION_AGENT = "invoke_agent";

    /** 活跃 trace 缓冲上限：未终结 trace 超过该数量后，新 trace 的 span 丢弃（防内存驻留）。 */
    private static final int MAX_ACTIVE_TRACES = 256;

    /** 单条轨迹聚合的 span 数上限：异常路径下的兜底，超过后该 trace 后续子 span 丢弃。 */
    private static final int MAX_SPANS_PER_TRACE = 512;

    /** 轨迹出口（生产装配为 TenantEnrichingTraceStore 装饰器，自动补租户维度）。 */
    private final TraceStore traceStore;

    /** 活跃 trace 缓冲：key=OTel traceId，value=已结束子 span 的结构化字段列表（按结束顺序）。 */
    private final ConcurrentHashMap<String, List<Map<String, Object>>> activeTraces = new ConcurrentHashMap<>();

    public TraceStoreSpanProcessor(TraceStore traceStore) {
        this.traceStore = traceStore;
    }

    /** 顶层 span 的缓冲在其开始时建立（子 span 终结早于顶层，须先有挂靠点）。 */
    @Override
    public boolean isStartRequired() {
        return true;
    }

    /** 顶层 span 终结即轨迹终态，必须监听结束事件。 */
    @Override
    public boolean isEndRequired() {
        return true;
    }

    @Override
    public void onStart(Context parentContext, io.opentelemetry.sdk.trace.ReadWriteSpan span) {
        // 仅顶层 invoke_agent 开始时建立聚合缓冲；孤儿/子 span 不建缓冲，其结束事件因无挂靠被丢弃。
        if (!FRAMEWORK_INSTRUMENTATION.equals(span.getInstrumentationScopeInfo().getName())) {
            return;
        }
        if (!OPERATION_AGENT.equals(span.getAttribute(OPERATION_NAME))) {
            return;
        }
        if (activeTraces.size() >= MAX_ACTIVE_TRACES && !activeTraces.containsKey(span.getSpanContext().getTraceId())) {
            return;
        }
        activeTraces.putIfAbsent(span.getSpanContext().getTraceId(), new ArrayList<>());
    }

    /**
     * span 结束：顶层 invoke_agent 聚合 flush 整条轨迹；框架子 span 追加到活跃缓冲；
     * 非框架来源或无归属的 span 丢弃。
     */
    @Override
    public void onEnd(ReadableSpan span) {
        if (!FRAMEWORK_INSTRUMENTATION.equals(span.getInstrumentationScopeInfo().getName())) {
            return;
        }
        String traceId = span.getSpanContext().getTraceId();
        String operation = span.getAttribute(OPERATION_NAME);
        if (OPERATION_AGENT.equals(operation)) {
            flush(span, traceId);
            return;
        }
        List<Map<String, Object>> buffered = activeTraces.get(traceId);
        if (buffered != null && buffered.size() < MAX_SPANS_PER_TRACE) {
            buffered.add(spanMap(span));
        }
    }

    /** 顶层 span 终结：聚合缓冲中的子 span 与顶层自身，写出一条轨迹并移除缓冲。 */
    private void flush(ReadableSpan topLevel, String traceId) {
        List<Map<String, Object>> spans = activeTraces.remove(traceId);
        List<Map<String, Object>> all = new ArrayList<>();
        if (spans != null) {
            all.addAll(spans);
        }
        all.add(spanMap(topLevel));
        InvocationContext identity = InvocationContext.current();
        traceStore.record(new TraceRecord(
                traceId,
                identity == null ? "" : String.valueOf(identity.userId()),
                "",
                "",
                Instant.ofEpochSecond(
                        0, topLevel.toSpanData().getStartEpochNanos()),
                List.copyOf(all)));
    }

    /** 把单个 span 转成结构化字段 Map：身份链、状态、时间与全部属性。 */
    private static Map<String, Object> spanMap(ReadableSpan span) {
        SpanData data = span.toSpanData();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", data.getName());
        out.put("spanId", data.getSpanContext().getSpanId());
        out.put("parentSpanId", data.getParentSpanContext().getSpanId());
        out.put("status", data.getStatus().getStatusCode().name());
        out.put("startEpochNanos", data.getStartEpochNanos());
        out.put("endEpochNanos", data.getEndEpochNanos());
        Map<String, Object> attributes = new LinkedHashMap<>();
        Attributes attrs = data.getAttributes();
        attrs.forEach((key, value) -> attributes.put(key.getKey(), value));
        out.put("attributes", attributes);
        return out;
    }
}
