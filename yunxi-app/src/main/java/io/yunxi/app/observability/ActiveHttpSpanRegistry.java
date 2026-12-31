package io.yunxi.app.observability;

import io.opentelemetry.api.trace.Span;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 活跃本地 HTTP server span 登记表：按 spanId 保存进程内真实 Span 引用。
 *
 * <p>W3C traceparent 字符串跨线程提取出的 Span 只是远程上下文包装，不能修改本地 span 状态；
 * 本表让运行时桥接层在捕获下游错误信号时能准确标记仍存活的本地 HTTP span，并在结束时移除防驻留。</p>
 */
public final class ActiveHttpSpanRegistry {

    private final Map<String, Span> activeSpans = new ConcurrentHashMap<>();

    public void register(String spanId, Span span) {
        if (spanId != null && span != null) {
            activeSpans.put(spanId, span);
        }
    }

    public Span find(String spanId) {
        return spanId == null ? null : activeSpans.get(spanId);
    }

    public void remove(String spanId) {
        if (spanId != null) {
            activeSpans.remove(spanId);
        }
    }

    /** 当前登记中的活跃 span 数量（供测试与诊断检查泄漏）。 */
    public int size() {
        return activeSpans.size();
    }
}
