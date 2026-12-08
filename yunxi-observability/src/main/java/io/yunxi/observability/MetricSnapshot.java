package io.yunxi.observability;

import java.time.Instant;
import java.util.Map;

/**
 * 平台指标的一次性不可变快照，供管理端面板展示。
 *
 * <p>指标名均为平台级聚合语义（如 agent.invocations / model.calls / tenant.active），
 * 不含租户明细维度，因此本快照不按租户过滤——这与审计/轨迹查询的 tenant 强制红线是不同性质的数据。</p>
 *
 * @param counters 计数器名 → 累计值
 * @param gauges 仪表名 → 最新读数
 * @param capturedAt 采集时刻
 */
public record MetricSnapshot(
        Map<String, Long> counters,
        Map<String, Double> gauges,
        Instant capturedAt) {

    /** 防御性不可变拷贝，保证快照不受后续写入影响。 */
    public MetricSnapshot {
        counters = Map.copyOf(counters);
        gauges = Map.copyOf(gauges);
    }
}
