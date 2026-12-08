package io.yunxi.app.admin;

import io.yunxi.observability.MetricRegistry;
import io.yunxi.observability.MetricSnapshot;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 控制平面：平台度量快照（只读）。
 *
 * <p>与审计/轨迹不同，指标是平台级聚合值（agent.invocations / model.calls / tenant.active 等），
 * 不含租户明细，故无需 tenantId 过滤；无需数据库查询，一次内存读取。</p>
 */
@RestController
@RequestMapping("/v1/admin/metrics")
public class MetricsQueryController {

    private final MetricRegistry metricRegistry;

    public MetricsQueryController(MetricRegistry metricRegistry) {
        this.metricRegistry = metricRegistry;
    }

    /** 返回全部计数器与仪表的不可变快照；时间显式转 ISO-8601 字符串，避免 Jackson 默认序列化为 epoch 小数。 */
    @GetMapping
    public java.util.Map<String, Object> snapshot() {
        MetricSnapshot snap = metricRegistry.snapshot();
        return java.util.Map.of(
                "counters", snap.counters(),
                "gauges", snap.gauges(),
                "capturedAt", snap.capturedAt().toString());
    }
}
