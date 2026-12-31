package io.yunxi.app.observability;

import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.trace.ReadWriteSpan;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.yunxi.observability.TraceStore;

/**
 * OTel SDK 管线上的轨迹采集桥：把 span 结束事件委托给统一的 {@link TraceAggregator}。
 *
 * <p>聚合、去重、迟到合并与概要计算全部集中在 TraceAggregator 单实例内，
 * 保证浏览器上报入口与 SDK 处理器共享同一聚合缓冲。仅按既定 instrumentation scope 白名单采集。</p>
 */
public final class TraceStoreSpanProcessor implements SpanProcessor {

    private final TraceAggregator aggregator;
    private final boolean ownsAggregator;

    /** 独立使用时的便捷构造：自建默认参数聚合器。 */
    public TraceStoreSpanProcessor(TraceStore traceStore) {
        this(new TraceAggregator(traceStore, 2_000L, 60_000L, "default", "yunxi-platform"), true);
    }

    /** 指定防抖静默窗口（毫秒），便于确定性测试与自定义装配。 */
    public TraceStoreSpanProcessor(TraceStore traceStore, long quietMillis) {
        this(new TraceAggregator(traceStore, quietMillis, 60_000L, "default", "yunxi-platform"), true);
    }

    /** 生产装配：注入共享的 TraceAggregator Bean。 */
    public TraceStoreSpanProcessor(TraceAggregator aggregator) {
        this(aggregator, false);
    }

    private TraceStoreSpanProcessor(TraceAggregator aggregator, boolean ownsAggregator) {
        this.aggregator = aggregator;
        this.ownsAggregator = ownsAggregator;
    }

    @Override
    public boolean isStartRequired() {
        return false;
    }

    @Override
    public boolean isEndRequired() {
        return true;
    }

    @Override
    public void onStart(Context parentContext, ReadWriteSpan span) {
        // 无需在 span 开始时建立缓冲：结束事件统一进聚合器合并。
    }

    @Override
    public void onEnd(ReadableSpan span) {
        aggregator.onSpanEnd(span);
    }

    @Override
    public void close() {
        if (ownsAggregator) {
            aggregator.close();
        }
    }
}
