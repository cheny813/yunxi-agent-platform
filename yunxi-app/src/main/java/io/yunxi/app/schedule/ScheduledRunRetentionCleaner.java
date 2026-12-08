package io.yunxi.app.schedule;

import io.yunxi.observability.ScheduledRunStore;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 调度执行记录保留期清理：按天删除超过保留期的终态记录，防止 {@code yunxi_scheduled_run}
 * 随触发次数无界增长（append-only 落库 + MEDIUMTEXT 全文回复）。
 *
 * <p>清理是幂等 DELETE，cluster 多实例并发执行无害；失败 fail-observable（WARN），
 * 不影响调度执行主链路。{@code yunxi.scheduler.run-retention-days<=0} 表示禁用。</p>
 */
@Component
public class ScheduledRunRetentionCleaner {

    /** 保留期清理日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(ScheduledRunRetentionCleaner.class);

    /** 执行记录存储（生产为 JdbcScheduledRunStore 落库实现）。 */
    private final ScheduledRunStore store;

    /** 保留天数；<=0 禁用清理。 */
    private final int retentionDays;

    public ScheduledRunRetentionCleaner(
            ScheduledRunStore store,
            @Value("${yunxi.scheduler.run-retention-days:30}") int retentionDays) {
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
                log.info("[调度记录] 保留期清理完成: 删除 {} 条早于 {} 的执行记录", removed, cutoff);
            }
        } catch (RuntimeException e) {
            log.warn("[调度记录] 保留期清理失败（不影响调度执行）: retentionDays={} 原因={}",
                    retentionDays, e.getMessage());
        }
    }
}
