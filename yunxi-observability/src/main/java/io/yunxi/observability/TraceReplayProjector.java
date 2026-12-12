package io.yunxi.observability;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** 把已落库的轨迹投影为确定性回放事件；排序只依赖轨迹自身，不读写任何外部状态。 */
public final class TraceReplayProjector {

    private TraceReplayProjector() {
    }

    /**
     * 按 span 起始时间升序生成回放事件；时间缺失排末尾，时间相同时保持原列表顺序。
     *
     * @param record 已读取的轨迹
     * @return 序号连续、偏移可复现的回放事件列表
     */
    public static List<TraceReplayEvent> project(TraceRecord record) {
        List<Map<String, Object>> spans = record.spans() == null ? List.of() : record.spans();
        List<IndexedSpan> indexed = new ArrayList<>(spans.size());
        for (int i = 0; i < spans.size(); i++) {
            indexed.add(IndexedSpan.of(i, spans.get(i)));
        }

        long base = indexed.stream()
                .filter(IndexedSpan::timed)
                .mapToLong(IndexedSpan::startEpochNanos)
                .min()
                .orElse(0L);

        indexed.sort(Comparator
                .comparing((IndexedSpan span) -> !span.timed())
                .thenComparingLong(span -> span.timed() ? span.startEpochNanos() : Long.MAX_VALUE)
                .thenComparingInt(IndexedSpan::originalIndex));

        List<TraceReplayEvent> events = new ArrayList<>(indexed.size());
        for (int i = 0; i < indexed.size(); i++) {
            IndexedSpan span = indexed.get(i);
            long offset = span.timed() ? span.startEpochNanos() - base : -1L;
            events.add(new TraceReplayEvent(i + 1L, offset, span.span()));
        }
        return List.copyOf(events);
    }

    /** 带原始序号与起始时间的 Span 视图，用于回放时统一计算相对偏移。 */
    private record IndexedSpan(int originalIndex, boolean timed, long startEpochNanos,
            Map<String, Object> span) {

        static IndexedSpan of(int index, Map<String, Object> span) {
            Object raw = span.get("startEpochNanos");
            if (raw instanceof Number number) {
                return new IndexedSpan(index, true, number.longValue(), span);
            }
            return new IndexedSpan(index, false, Long.MAX_VALUE, span);
        }
    }
}
