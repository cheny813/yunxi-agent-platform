package io.yunxi.observability;

import java.util.Map;

/**
 * 轨迹回放中的单个 span 事件。
 *
 * @param sequence    事件序号，从 1 开始
 * @param offsetNanos 相对本条轨迹最早有效起始时间的纳秒偏移；时间缺失时为 -1
 * @param span        原始 span 字段，不做语义改写
 */
public record TraceReplayEvent(long sequence, long offsetNanos, Map<String, Object> span) {
}
