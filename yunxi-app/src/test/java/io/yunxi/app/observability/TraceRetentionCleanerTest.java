package io.yunxi.app.observability;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.yunxi.observability.TraceStore;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link TraceRetentionCleaner} 行为测试：保留期闸门与清理调用语义。
 *
 * <p>{@code yunxi.trace.retention-days<=0} 表示禁用清理（不触碰存储）；
 * 正常路径按当前时刻减保留天数计算截止时刻执行幂等清理；清理失败不外抛（不影响业务链路）。</p>
 */
class TraceRetentionCleanerTest {

    /** retentionDays<=0 时禁用清理：不调用存储的 purgeOlderThan。 */
    @Test
    void nonPositiveRetentionDaysDisablesPurge() {
        TraceStore store = Mockito.mock(TraceStore.class);
        new TraceRetentionCleaner(store, 0).purgeExpired();
        new TraceRetentionCleaner(store, -5).purgeExpired();
        verify(store, never()).purgeOlderThan(any());
    }

    /** 正常路径：按「当前时刻 - 保留天数」为截止时刻清理，且不外抛异常。 */
    @Test
    void purgeUsesCutoffOfNowMinusRetentionDays() {
        TraceStore store = Mockito.mock(TraceStore.class);
        when(store.purgeOlderThan(any())).thenReturn(7);
        TraceRetentionCleaner cleaner = new TraceRetentionCleaner(store, 30);

        long before = Instant.now().getEpochSecond();
        cleaner.purgeExpired();
        long after = Instant.now().getEpochSecond();

        ArgumentCaptor<Instant> cutoff = ArgumentCaptor.forClass(Instant.class);
        verify(store).purgeOlderThan(cutoff.capture());
        assertTrue(cutoff.getValue().getEpochSecond() >= before - 30 * 86400
                        && cutoff.getValue().getEpochSecond() <= after - 30 * 86400 + 1,
                "截止时刻应为 now - 30 天");
    }

    /** 存储清理失败（RuntimeException）时清理器吞掉异常，不影响调度线程。 */
    @Test
    void purgeFailureIsSwallowed() {
        TraceStore store = Mockito.mock(TraceStore.class);
        when(store.purgeOlderThan(any())).thenThrow(new IllegalStateException("db down"));
        new TraceRetentionCleaner(store, 30).purgeExpired();
        verify(store).purgeOlderThan(any());
    }
}
