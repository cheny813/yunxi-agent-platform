package io.yunxi.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 管理操作审计契约：事件追加、不可变快照、payload 防御性拷贝。 */
class InMemoryAdminAuditSinkTest {

    @Test
    void emit_appendsEvent_andReturnsImmutableSnapshot() {
        InMemoryAdminAuditSink sink = new InMemoryAdminAuditSink();
        AdminAuditEvent event = new AdminAuditEvent(
                Instant.now(), "admin", "t1", "application.register", "app-1", "SUCCESS", Map.of("k", "v"));

        sink.emit(event);
        List<AdminAuditEvent> snapshot = sink.snapshot();

        assertEquals(1, snapshot.size());
        assertEquals("application.register", snapshot.get(0).action());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.add(event));
    }

    @Test
    void emit_payloadIsDefensivelyCopied() {
        InMemoryAdminAuditSink sink = new InMemoryAdminAuditSink();
        Map<String, Object> mutable = new java.util.HashMap<>();
        mutable.put("k", "v");
        AdminAuditEvent event = new AdminAuditEvent(
                Instant.now(), "admin", "t1", "credential.create", "key-1", "SUCCESS", mutable);

        sink.emit(event);
        mutable.put("k", "tampered");

        assertEquals("v", sink.snapshot().get(0).payload().get("k"));
    }
}
