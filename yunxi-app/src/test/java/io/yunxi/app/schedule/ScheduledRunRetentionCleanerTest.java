package io.yunxi.app.schedule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yunxi.observability.ScheduledRunQuery;
import io.yunxi.observability.ScheduledRunRecord;
import io.yunxi.observability.ScheduledRunStore;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * {@link ScheduledRunRetentionCleaner} 行为测试：保留期换算、禁用语义与失败消化。
 *
 * <p>纯单元测试：以进程内桩存储替代落库实现，无外部依赖。</p>
 */
class ScheduledRunRetentionCleanerTest {

    /** 记录 purge 调用的桩存储。 */
    static final class RecordingStore implements ScheduledRunStore {
        final List<ScheduledRunRecord> recorded = new ArrayList<>();
        Instant purgedCutoff;
        int purgeResult;
        RuntimeException purgeFailure;

        @Override
        public void record(ScheduledRunRecord record) {
            recorded.add(record);
        }

        @Override
        public List<ScheduledRunRecord> query(ScheduledRunQuery query) {
            return List.of();
        }

        @Override
        public int purgeOlderThan(Instant cutoff) {
            this.purgedCutoff = cutoff;
            if (purgeFailure != null) {
                throw purgeFailure;
            }
            return purgeResult;
        }
    }

    /** 清理截止时间 = 当前时刻 - 保留天数。 */
    @Test
    void purgeDelegatesWithCutoffNowMinusRetentionDays() {
        RecordingStore store = new RecordingStore();
        ScheduledRunRetentionCleaner cleaner = new ScheduledRunRetentionCleaner(store, 30);
        Instant before = Instant.now();
        cleaner.purgeExpired();
        Instant after = Instant.now();
        assertNotNull(store.purgedCutoff, "保留期清理必须真实调用存储");
        // 执行时刻落在 [before, after]，截止时间应为执行时刻 - 30 天。
        assertTrue(!store.purgedCutoff.isBefore(before.minus(Duration.ofDays(30)))
                        && !store.purgedCutoff.isAfter(after.minus(Duration.ofDays(30))),
                "截止时间应等于执行时刻减 30 天保留期");
    }

    /** 保留天数 <=0 表示禁用清理：不触碰存储。 */
    @Test
    void nonPositiveRetentionDisablesPurge() {
        RecordingStore store = new RecordingStore();
        new ScheduledRunRetentionCleaner(store, 0).purgeExpired();
        new ScheduledRunRetentionCleaner(store, -1).purgeExpired();
        assertNull(store.purgedCutoff, "禁用状态下不得调用存储");
    }

    /** 存储清理失败 fail-observable：不向调度线程抛出。 */
    @Test
    void purgeFailureDoesNotPropagate() {
        RecordingStore store = new RecordingStore();
        store.purgeFailure = new IllegalStateException("db down");
        new ScheduledRunRetentionCleaner(store, 30).purgeExpired();
        assertNotNull(store.purgedCutoff, "失败路径同样必须先真实调用存储");
    }
}
