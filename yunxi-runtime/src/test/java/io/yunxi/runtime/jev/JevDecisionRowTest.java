package io.yunxi.runtime.jev;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.yunxi.observability.AuditEvent;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** AuditEvent → 决策行字段的映射（TDD）。 */
class JevDecisionRowTest {

    private static AuditEvent screenEvent() {
        return new AuditEvent("jev_screen", "user-1", Instant.parse("2026-12-02T10:00:00Z"), Map.of(
                "phase", "input",
                "outcome", "BLOCK",
                "tenant", "tenant-1",
                "app", "app-1",
                "trace", "trace-1",
                "hazards", List.of("jailbreak", "harm"),
                "scores", Map.of("jailbreak", 0.95),
                "hazard_or_metric", "jailbreak,harm",
                "model", "ollama:tev1:0.8b",
                "latency_ms", 120L));
    }

    @Test
    void mapsGuardrailDecision() {
        JevDecisionRow row = JevDecisionRow.from(screenEvent(), "jailbreak,harm", "{}");

        assertEquals("INPUT_GUARD", row.stage());
        assertEquals("BLOCK", row.decision());
        assertEquals("tenant-1", row.tenantId());
        assertEquals("app-1", row.appId());
        assertEquals("user-1", row.userId());
        assertEquals("trace-1", row.traceId());
        assertEquals("ollama:tev1:0.8b", row.judgeModel());
        assertEquals(120L, row.latencyMs());
    }

    @Test
    void outputPhaseMapsToOutputGuard() {
        AuditEvent event = new AuditEvent("jev_screen", "u", Instant.now(), Map.of("phase", "output"));

        assertEquals("OUTPUT_GUARD", JevDecisionRow.from(event, "", "{}").stage());
    }

    @Test
    void traceEvalEventMapsToTraceEvalStage() {
        AuditEvent event = new AuditEvent("jev_trace_eval", "u", Instant.now(), Map.of(
                "passed", true, "results", List.of("groundedness:DECIDED")));

        JevDecisionRow row = JevDecisionRow.from(event, "groundedness", "{}");

        assertEquals("TRACE_EVAL", row.stage());
        assertEquals("PASS", row.decision(), "报告 passed=true 映射为 PASS");
        assertEquals("groundedness", row.hazardOrMetric());
    }

    @Test
    void failedTraceEvalMapsToEvalFail() {
        AuditEvent event = new AuditEvent("jev_trace_eval", "u", Instant.now(), Map.of("passed", false));

        assertEquals("EVAL_FAIL", JevDecisionRow.from(event, "", "{}").decision());
    }

    @Test
    void nullFieldsAreTolerated() {
        AuditEvent event = new AuditEvent("jev_screen", null, Instant.now(), Map.of());

        JevDecisionRow row = JevDecisionRow.from(event, "", "{}");

        assertNull(row.tenantId());
        assertNull(row.userId());
        assertEquals("PASS", row.decision(), "缺 outcome 时保守记 PASS（未阻断）");
    }
}
