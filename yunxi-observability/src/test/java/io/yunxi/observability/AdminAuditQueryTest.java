package io.yunxi.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 管理审计查询契约：tenantId 强制过滤（红线），可选按 action/operator/时间范围过滤，分页按时间倒序。 */
class AdminAuditQueryTest {

    private static AdminAuditEvent event(String tenant, String action, String operator, String at) {
        return new AdminAuditEvent(Instant.parse(at), operator, tenant, action, "target", "SUCCESS", Map.of());
    }

    private static InMemoryAdminAuditSink sinkWithEvents() {
        InMemoryAdminAuditSink sink = new InMemoryAdminAuditSink();
        sink.emit(event("t1", "application.register", "alice", "2026-01-01T00:00:00Z"));
        sink.emit(event("t2", "application.register", "bob", "2026-01-02T00:00:00Z"));
        sink.emit(event("t1", "credential.rotate", "alice", "2026-01-03T00:00:00Z"));
        sink.emit(event("t1", "application.register", "bob", "2026-01-04T00:00:00Z"));
        return sink;
    }

    @Test
    void queryRequiresTenantId() {
        assertThrows(IllegalArgumentException.class,
                () -> AdminAuditQuery.of(null, 0, 10));
        assertThrows(IllegalArgumentException.class,
                () -> AdminAuditQuery.of("  ", 0, 10));
    }

    @Test
    void queryFiltersByTenantOnly() {
        List<AdminAuditEvent> rows = sinkWithEvents().query(AdminAuditQuery.of("t1", 0, 10));
        assertEquals(3, rows.size());
        assertTrue(rows.stream().allMatch(e -> "t1".equals(e.tenantId())));
    }

    @Test
    void queryOrdersNewestFirst() {
        List<AdminAuditEvent> rows = sinkWithEvents().query(AdminAuditQuery.of("t1", 0, 10));
        assertEquals(Instant.parse("2026-01-04T00:00:00Z"), rows.get(0).at());
        assertEquals(Instant.parse("2026-01-01T00:00:00Z"), rows.get(2).at());
    }

    @Test
    void queryPaginates() {
        InMemoryAdminAuditSink sink = sinkWithEvents();
        assertEquals(2, sink.query(AdminAuditQuery.of("t1", 0, 2)).size());
        List<AdminAuditEvent> page2 = sink.query(AdminAuditQuery.of("t1", 2, 2));
        assertEquals(1, page2.size());
        assertEquals("application.register", page2.get(0).action());
    }

    @Test
    void queryFiltersByActionAndOperator() {
        InMemoryAdminAuditSink sink = sinkWithEvents();
        AdminAuditQuery byAction = new AdminAuditQuery("t1", "credential.rotate", null, null, null, 0, 10);
        assertEquals(1, sink.query(byAction).size());
        AdminAuditQuery byOperator = new AdminAuditQuery("t1", null, "bob", null, null, 0, 10);
        assertEquals(1, sink.query(byOperator).size());
    }

    @Test
    void queryFiltersByTimeRange() {
        InMemoryAdminAuditSink sink = sinkWithEvents();
        AdminAuditQuery range = new AdminAuditQuery(
                "t1", null, null,
                Instant.parse("2026-01-02T00:00:00Z"),
                Instant.parse("2026-01-03T23:59:59Z"), 0, 10);
        List<AdminAuditEvent> rows = sink.query(range);
        assertEquals(1, rows.size());
        assertEquals("credential.rotate", rows.get(0).action());
    }

    @Test
    void queryValidatesPagination() {
        assertThrows(IllegalArgumentException.class, () -> new AdminAuditQuery("t1", null, null, null, null, -1, 10));
        assertThrows(IllegalArgumentException.class, () -> new AdminAuditQuery("t1", null, null, null, null, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new AdminAuditQuery("t1", null, null, null, null, 0, 201));
    }
}
