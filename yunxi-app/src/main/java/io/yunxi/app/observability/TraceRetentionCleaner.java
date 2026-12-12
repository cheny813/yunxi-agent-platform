package io.yunxi.app.observability;

import io.yunxi.observability.TraceStore;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 轨迹保留期清理：按天删除超过保留期的轨迹行，防止 {@code yunxi_trace}
 * 随调用次数无界增长（落库 + spans_json 全文）。
 *
 * <p>清理是幂等 DELETE，cluster 多实例并发执行无害；失败 fail-observable（WARN），
 * 不影响业务主链路。{@code yunxi.trace.retention-days<=0} 表示禁用。由
 * {@code RuntimeConfiguration#traceRetentionCleaner} 以 Bean 形式装配，非组件扫描。</p>
 */
public class TraceRetentionCleaner {

    /** 保留期清理日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(TraceRetentionCleaner.class);

    /** 轨迹存储（生产为 JdbcTraceStore 落库实现，经出口装饰器转发）。 */
    private final TraceStore store;

    /** 保留天数；<=0 禁用清理。 */
    private final int retentionDays;

    /** 注入轨迹存储与保留天数构造清理器（保留天数由装配点从配置注入）。 */
    public TraceRetentionCleaner(TraceStore store, int retentionDays) {
        this.store = store;
        this.retentionDays = retentionDays;
    }

    /** 启动 1 分钟后首跑，此后每 24 小时清理一次。 */
    @Scheduled(initialDelay = 60_000L, fixedDelay = 24 * 3600 * 1000L)
    public void purgeExpired() {
        if (retentionDays <= 0) {
            return;
        }
        try {
            Instant cutoff = Instant.now().minus(Duration.ofDays(retentionDays));
            int removed = store.purgeOlderThan(cutoff);
            if (removed > 0) {
                log.info("[Trace] 保留期清理完成: 删除 {} 条早于 {} 的轨迹", removed, cutoff);
            }
        } catch (RuntimeException e) {
            log.warn("[Trace] 保留期清理失败（不影响业务链路）: retentionDays={} 原因={}",
                    retentionDays, e.getMessage());
        }
    }
}
