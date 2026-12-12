package io.yunxi.observability;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 轨迹回放投影契约：按起始时间稳定排序、相对偏移从最早有效时间起算、缺失时间排末尾。 */
class TraceReplayProjectorTest {

    @Test
    void projectsSpansInStableChronologicalOrder() {
        Map<String, Object> late = Map.of("spanId", "late", "startEpochNanos", 300L);
        Map<String, Object> earlyA = Map.of("spanId", "early-a", "startEpochNanos", 100L);
        Map<String, Object> earlyB = Map.of("spanId", "early-b", "startEpochNanos", 100L);
        Map<String, Object> missing = Map.of("spanId", "missing");
        TraceRecord record = new TraceRecord(
                "t1", "alice", "tenant-a", "s1",
                Instant.parse("2026-01-01T00:00:00Z"),
                List.of(late, earlyA, missing, earlyB));

        List<TraceReplayEvent> events = TraceReplayProjector.project(record);

        assertThat(events).hasSize(4);
        assertThat(events.stream().map(event -> event.span().get("spanId")).toList())
                .containsExactly("early-a", "early-b", "late", "missing");
        assertThat(events.stream().map(TraceReplayEvent::sequence).toList())
                .containsExactly(1L, 2L, 3L, 4L);
        assertThat(events.stream().map(TraceReplayEvent::offsetNanos).toList())
                .containsExactly(0L, 0L, 200L, -1L);
        assertThat(events.get(0).span()).isSameAs(earlyA);
    }

    @Test
    void emptySpansProduceEmptyProjection() {
        TraceRecord record = new TraceRecord(
                "t2", "alice", "tenant-a", "s1",
                Instant.parse("2026-01-01T00:00:00Z"), List.of());

        assertThat(TraceReplayProjector.project(record)).isEmpty();
    }
}
