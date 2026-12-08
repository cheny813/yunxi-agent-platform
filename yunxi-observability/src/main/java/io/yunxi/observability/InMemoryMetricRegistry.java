package io.yunxi.observability;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 测试与演示用的内存版 {@link MetricRegistry}。
 */
public class InMemoryMetricRegistry implements MetricRegistry {

    /** 计数器表：key=指标名，value=原子累加值。 */
    private final ConcurrentHashMap<String, AtomicLong> counters = new ConcurrentHashMap<>();
    /** 仪表盘表：key=指标名，value=最新瞬时值（覆盖式写入）。 */
    private final ConcurrentHashMap<String, Double> gauges = new ConcurrentHashMap<>();

    /** 原子递增计数器；名称不存在时初始化为 0。 */
    @Override
    public void incrementCounter(String name) {
        counters.computeIfAbsent(name, k -> new AtomicLong()).incrementAndGet();
    }

    /** 写入仪表盘瞬时值（覆盖同名的旧值）。 */
    @Override
    public void recordGauge(String name, double value) {
        gauges.put(name, value);
    }

    /** 读取计数器当前值；名称不存在时返回 0。 */
    public long counter(String name) {
        AtomicLong value = counters.get(name);
        return value == null ? 0L : value.get();
    }

    /** 读取仪表盘当前值；名称不存在时返回 {@code null}。 */
    public Double gauge(String name) {
        return gauges.get(name);
    }

    /** 一次性读取全部计数与仪表读数，返回不可变快照（ConcurrentHashMap 迭代期间各条目独立原子读）。 */
    @Override
    public MetricSnapshot snapshot() {
        Map<String, Long> countersCopy = new LinkedHashMap<>();
        counters.forEach((name, value) -> countersCopy.put(name, value.get()));
        return new MetricSnapshot(countersCopy, new LinkedHashMap<>(gauges), Instant.now());
    }
}
