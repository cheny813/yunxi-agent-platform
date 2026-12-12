package io.yunxi.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * {@link InMemoryTraceStore} 行为测试：轨迹写入 / 读取 / 幂等覆盖 / 容量淘汰。
 *
 * <p>本类使用进程内实现，无外部依赖，属于纯单元测试。
 */
class InMemoryTraceStoreTest {

    private static TraceRecord rec(String traceId, String userId) {
        return new TraceRecord(traceId, userId, "", "session-1", Instant.now(), List.of());
    }

    @Test
    void recordThenReadReturnsSameRecord() {
        InMemoryTraceStore store = new InMemoryTraceStore();
        store.record(rec("t1", "u1"));
        TraceRecord loaded = store.read("t1");
        assertEquals("t1", loaded.traceId());
        assertEquals("u1", loaded.userId());
    }

    @Test
    void readUnknownTraceIdReturnsNull() {
        assertNull(new InMemoryTraceStore().read("missing"));
    }

    @Test
    void recordOverwritesByIdempotent() {
        InMemoryTraceStore store = new InMemoryTraceStore();
        store.record(new TraceRecord("t1", "u1", "", "s1", Instant.now(), List.of()));
        store.record(new TraceRecord("t1", "u2", "", "s2", Instant.now(), List.of()));
        // 同 traceId 必须幂等覆盖，读取返回最新一次写入。
        assertEquals("u2", store.read("t1").userId());
    }

    @Test
    void capacityBoundEvictsOldestRecords() {
        // 容量上限：超出后淘汰最旧轨迹，防止长驻进程内存无界增长。
        InMemoryTraceStore store = new InMemoryTraceStore(3);
        for (int i = 1; i <= 5; i++) {
            store.record(rec("t" + i, "u"));
        }
        assertNull(store.read("t1"));
        assertNull(store.read("t2"));
        assertEquals("t3", store.read("t3").traceId());
    }

    @Test
    void capacityBoundReAdmitsEvictedTraceId() {
        // 被淘汰的 traceId 再次写入时重新入序（seen 记录随淘汰一并移除）。
        InMemoryTraceStore store = new InMemoryTraceStore(2);
        store.record(rec("t1", "u"));
        store.record(rec("t2", "u"));
        store.record(rec("t3", "u"));
        store.record(rec("t1", "u2"));
        assertEquals("u2", store.read("t1").userId());
    }
}
