package io.yunxi.runtime.jev;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yunxi.observability.AuditEvent;
import io.yunxi.observability.AuditSink;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** JEV 决策分流 sink：只拦截 jev_* 事件写结构化存储，其余原样转发（TDD）。 */
class JevDecisionSinkTest {

    private static AuditEvent event(String type, Map<String, Object> payload) {
        return new AuditEvent(type, "user-1", Instant.parse("2026-12-02T10:00:00Z"), payload);
    }

    @Test
    void jevScreenEventIsPersistedAndForwarded() {
        List<AuditEvent> forwarded = new ArrayList<>();
        List<AuditEvent> persisted = new ArrayList<>();
        JevDecisionSink sink = new JevDecisionSink(forwarded::add, persisted::add);
        AuditEvent event = event("jev_screen", Map.of(
                "phase", "input", "outcome", "BLOCK", "tenant", "tenant-1", "trace", "trace-1"));

        sink.accept(event);

        assertEquals(1, persisted.size());
        assertEquals(event, persisted.get(0));
        assertEquals(1, forwarded.size(), "既有审计出口不能丢（Redis / 内存仍保留）");
    }

    @Test
    void jevTraceEvalEventIsPersisted() {
        List<AuditEvent> persisted = new ArrayList<>();
        JevDecisionSink sink = new JevDecisionSink(event -> {}, persisted::add);

        sink.accept(event("jev_trace_eval", Map.of("trace", "t", "passed", true)));

        assertEquals(1, persisted.size());
    }

    @Test
    void nonJevEventSkipsPersistenceButForwards() {
        List<AuditEvent> forwarded = new ArrayList<>();
        List<AuditEvent> persisted = new ArrayList<>();
        JevDecisionSink sink = new JevDecisionSink(forwarded::add, persisted::add);
        AuditEvent event = event("admin_config_change", Map.of("action", "update"));

        sink.accept(event);

        assertTrue(persisted.isEmpty());
        assertEquals(1, forwarded.size());
    }

    @Test
    void persistenceFailureDoesNotBreakAuditForward() {
        List<AuditEvent> forwarded = new ArrayList<>();
        JevDecisionSink sink = new JevDecisionSink(forwarded::add, event -> {
            throw new IllegalStateException("DB down");
        });

        sink.accept(event("jev_screen", Map.of("outcome", "PASS")));

        assertEquals(1, forwarded.size(), "落库失败不得影响既有审计出口");
    }

    @Test
    void eventTypePrefixIsCaseSensitive() {
        List<AuditEvent> persisted = new ArrayList<>();
        JevDecisionSink sink = new JevDecisionSink(event -> {}, persisted::add);

        sink.accept(event("JEV_SCREEN", Map.of()));

        assertTrue(persisted.isEmpty());
    }

    @Test
    void payloadIsCopiedDefensively() {
        Map<String, Object> mutable = new LinkedHashMap<>(Map.of("outcome", "PASS"));
        List<AuditEvent> persisted = new ArrayList<>();
        JevDecisionSink sink = new JevDecisionSink(event -> {}, persisted::add);

        sink.accept(event("jev_screen", mutable));
        mutable.put("outcome", "BLOCK");

        assertEquals("PASS", persisted.get(0).payload().get("outcome"));
    }
}
