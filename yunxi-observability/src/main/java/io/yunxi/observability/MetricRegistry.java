package io.yunxi.observability;

/**
 * 可观测平面。最小度量面：计数器与仪表盘。运行时与织面在此记录；生产装配可桥接到 Micrometer / Prometheus。
 */
public interface MetricRegistry {

    /** 递增指定名称的计数器（名称不存在时初始化为 0 后再 +1）。 */
    void incrementCounter(String name);

    /** 记录指定名称的仪表盘瞬时值（覆盖同名旧值）。 */
    void recordGauge(String name, double value);

    /**
     * 一次性读取全部计数器与仪表读数，返回不可变快照。
     *
     * <p>指标均为平台级聚合值（不含租户明细），无需按租户过滤；管理端面板只读此快照。</p>
     */
    MetricSnapshot snapshot();
}
