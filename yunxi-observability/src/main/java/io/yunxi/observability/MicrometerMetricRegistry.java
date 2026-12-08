package io.yunxi.observability;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 生产用 {@link MetricRegistry}：把平台度量桥接到 Micrometer 导出通道。
 *
 * <p>{@link MetricRegistry} 仍是平台唯一的度量记录入口（本类不改消费方 API），Micrometer 只承担导出职责：
 * 进程内注册的 {@code MeterRegistry} 若挂有注册表实现（如 OTLP），度量即经该通道上报；无导出器时度量仍可经
 * actuator 指标端点读取，成本仅为内存计量。仪表盘用同名 {@link AtomicReference} 承载"覆盖式"语义，
 * 保证与 {@link InMemoryMetricRegistry} 契约一致（重复写入取最新值，不累加）。
 */
public class MicrometerMetricRegistry implements MetricRegistry {

    /** 进程内 Micrometer 注册表，承担度量导出职责。 */
    private final MeterRegistry meterRegistry;
    /** 仪表盘读数表：key=指标名，value=承载最新值的原子引用；gauge 只注册一次。 */
    private final ConcurrentHashMap<String, AtomicReference<Double>> gauges = new ConcurrentHashMap<>();
    /** 本 registry 注册过的计数器名：快照只导出平台度量，不混入 JVM 等第三方 meter。 */
    private final Set<String> counterNames = ConcurrentHashMap.newKeySet();

    /**
     * @param meterRegistry 进程内 Micrometer registry（由装配层提供，不可为 {@code null}）
     */
    public MicrometerMetricRegistry(MeterRegistry meterRegistry) {
        this.meterRegistry = Objects.requireNonNull(meterRegistry, "meterRegistry");
    }

    /** 递增计数器；同名多次调用累加，首次调用从 0 开始。 */
    @Override
    public void incrementCounter(String name) {
        counterNames.add(name);
        meterRegistry.counter(name).increment();
    }

    /** 写入仪表盘瞬时值（覆盖同名旧值）；同名 gauge 只注册一次，之后仅更新其读数。 */
    @Override
    public void recordGauge(String name, double value) {
        gauges.computeIfAbsent(name, this::registerGauge).set(value);
    }

    /** 首次写入同名 gauge 时向 Micrometer 注册一次，返回承载读数的原子引用（初值 NaN）。 */
    private AtomicReference<Double> registerGauge(String name) {
        AtomicReference<Double> value = new AtomicReference<>(Double.NaN);
        Gauge.builder(name, value, AtomicReference::get).register(meterRegistry);
        return value;
    }

    /**
     * 从 Micrometer 读取本 registry 注册过的度量，返回不可变快照。
     *
     * <p>只读本 registry 的名字集合，避免把 JVM / Http 等第三方 meter 混进平台面板。</p>
     */
    @Override
    public MetricSnapshot snapshot() {
        Map<String, Long> countersCopy = new LinkedHashMap<>();
        for (String name : counterNames) {
            io.micrometer.core.instrument.Counter counter =
                    meterRegistry.find(name).counter();
            if (counter != null) {
                countersCopy.put(name, (long) counter.count());
            }
        }
        Map<String, Double> gaugesCopy = new LinkedHashMap<>();
        gauges.forEach((name, value) -> gaugesCopy.put(name, value.get()));
        return new MetricSnapshot(countersCopy, gaugesCopy, Instant.now());
    }
}
