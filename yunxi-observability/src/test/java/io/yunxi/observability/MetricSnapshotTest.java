package io.yunxi.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

/** 指标快照契约：一次性读取全部计数器与仪表盘读数，返回不可变副本，空注册表返回空图。 */
class MetricSnapshotTest {

    @Test
    void inMemorySnapshotReturnsAllMetrics() {
        InMemoryMetricRegistry reg = new InMemoryMetricRegistry();
        reg.incrementCounter("agent.invocations");
        reg.incrementCounter("agent.invocations");
        reg.incrementCounter("tool.calls");
        reg.recordGauge("yunxi.intent.latency.ms", 12.5);

        MetricSnapshot snap = reg.snapshot();
        assertEquals(2L, snap.counters().get("agent.invocations"));
        assertEquals(1L, snap.counters().get("tool.calls"));
        assertEquals(12.5, snap.gauges().get("yunxi.intent.latency.ms"));
        assertTrue(snap.capturedAt() != null);
    }

    @Test
    void inMemorySnapshotIsImmutable() {
        InMemoryMetricRegistry reg = new InMemoryMetricRegistry();
        reg.incrementCounter("c");
        MetricSnapshot snap = reg.snapshot();
        assertThrows(UnsupportedOperationException.class,
                () -> snap.counters().put("other", 1L));
        reg.incrementCounter("c");
        assertEquals(1L, snap.counters().get("c"), "快照不受后续写入影响");
    }

    @Test
    void emptyRegistryReturnsEmptySnapshot() {
        MetricSnapshot snap = new InMemoryMetricRegistry().snapshot();
        assertTrue(snap.counters().isEmpty());
        assertTrue(snap.gauges().isEmpty());
    }

    @Test
    void micrometerSnapshotReturnsAllMetrics() {
        MicrometerMetricRegistry reg = new MicrometerMetricRegistry(new SimpleMeterRegistry());
        reg.incrementCounter("model.calls");
        reg.incrementCounter("model.calls");
        reg.incrementCounter("tool.call.rate_limited");
        reg.recordGauge("queue.depth", 9.0);

        MetricSnapshot snap = reg.snapshot();
        assertEquals(2L, snap.counters().get("model.calls"));
        assertEquals(1L, snap.counters().get("tool.call.rate_limited"));
        assertEquals(9.0, snap.gauges().get("queue.depth"));
    }
}
