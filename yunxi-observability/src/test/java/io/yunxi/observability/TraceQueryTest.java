package io.yunxi.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 轨迹查询契约：tenantId 强制过滤，可选按 userId/sessionId/时间范围收窄，分页按创建时间倒序。 */
class TraceQueryTest {

    private static TraceRecord trace(String id, String user, String tenant, String session, String at) {
        return new TraceRecord(id, user, tenant, session, Instant.parse(at), List.of(Map.of("kind", "test")));
    }

    private static InMemoryTraceStore storeWithTraces() {
        InMemoryTraceStore store = new InMemoryTraceStore();
        store.record(trace("t1-a", "alice", "tenant-a", "s1", "2026-01-01T00:00:00Z"));
        store.record(trace("t2-a", "bob", "tenant-b", "s2", "2026-01-02T00:00:00Z"));
        store.record(trace("t1-b", "alice", "tenant-a", "s3", "2026-01-03T00:00:00Z"));
        store.record(trace("t1-c", "bob", "tenant-a", "s1", "2026-01-04T00:00:00Z"));
        return store;
    }

    @Test
    void queryRequiresTenantId() {
        assertThrows(IllegalArgumentException.class, () -> new TraceQuery(null, null, null, null, null, 0, 10));
        assertThrows(IllegalArgumentException.class, () -> new TraceQuery("  ", null, null, null, null, 0, 10));
    }

    @Test
    void queryFiltersByTenantAndOrdersNewestFirst() {
        List<TraceSummary> rows = storeWithTraces().query(new TraceQuery("tenant-a", null, null, null, null, 0, 10));
        assertEquals(3, rows.size());
        assertTrue(rows.stream().allMatch(r -> "tenant-a".equals(r.tenantId())));
        assertEquals("t1-c", rows.get(0).traceId());
        assertEquals("t1-a", rows.get(2).traceId());
        assertEquals(1, rows.get(0).spanCount(), "列表投影携带 span 计数、不含 spans 正文");
    }

    @Test
    void queryFiltersByUserAndSession() {
        InMemoryTraceStore store = storeWithTraces();
        assertEquals(2, store.query(new TraceQuery("tenant-a", "alice", null, null, null, 0, 10)).size());
        assertEquals(2, store.query(new TraceQuery("tenant-a", null, "s1", null, null, 0, 10)).size());
        assertEquals(1, store.query(new TraceQuery("tenant-a", "alice", "s3", null, null, 0, 10)).size());
    }

    @Test
    void queryFiltersByTimeRangeAndPaginates() {
        InMemoryTraceStore store = storeWithTraces();
        TraceQuery range = new TraceQuery("tenant-a", null, null,
                Instant.parse("2026-01-02T00:00:00Z"), Instant.parse("2026-01-03T23:59:59Z"), 0, 10);
        assertEquals(1, store.query(range).size());
        assertEquals(2, store.query(new TraceQuery("tenant-a", null, null, null, null, 0, 2)).size());
        assertEquals(1, store.query(new TraceQuery("tenant-a", null, null, null, null, 2, 2)).size());
    }

    @Test
    void queryValidatesPaginationAndTimeRange() {
        assertThrows(IllegalArgumentException.class,
                () -> new TraceQuery("t", null, null, null, null, -1, 10));
        assertThrows(IllegalArgumentException.class,
                () -> new TraceQuery("t", null, null, null, null, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new TraceQuery("t", null, null, Instant.parse("2026-01-02T00:00:00Z"),
                        Instant.parse("2026-01-01T00:00:00Z"), 0, 10));
    }
}
