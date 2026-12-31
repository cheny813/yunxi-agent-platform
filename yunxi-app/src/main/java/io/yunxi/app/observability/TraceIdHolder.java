package io.yunxi.app.observability;

/** 调用上下文中承载本次执行对齐后的 OTel traceId（供账本与轨迹同源使用）。 */
public record TraceIdHolder(String traceId) {
}
