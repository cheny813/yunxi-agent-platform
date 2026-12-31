package io.yunxi.app.diagnosis;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 规则预诊断引擎：八类典型故障与兜底规则的确定性命中测试。 */
class RuleDiagnosisEngineTest {

    private final RuleDiagnosisEngine engine = new RuleDiagnosisEngine();

    private static Map<String, Object> span(String id, String name, String source, String status,
            String desc, Map<String, Object> attributes, List<Map<String, Object>> events) {
        return Map.of("spanId", id, "name", name, "source", source, "status", status,
                "statusDescription", desc, "attributes", attributes, "events", events);
    }

    private static List<Map<String, Object>> exceptionEvent(String type, String message) {
        return List.of(Map.of("name", "exception", "attributes",
                Map.of("exception.type", type, "exception.message", message)));
    }

    @Test
    void browserJsErrorDetected() {
        var findings = engine.evaluate(List.of(span("b1", "vue.component.error", "browser", "ERROR",
                "TypeError: boom", Map.of("component.name", "FooView"), exceptionEvent("TypeError", "boom"))));
        assertThat(findings).anySatisfy(f -> {
            assertThat(f.code()).isEqualTo("BROWSER_JS_ERROR");
            assertThat(f.location()).isEqualTo("BROWSER");
        });
    }

    @Test
    void quotaFailureInsideHttp200IsStillDetectedByErrorCode() {
        var findings = engine.evaluate(List.of(span("http1", "http.server POST", "http", "ERROR",
                "Tenant quota exceeded", Map.of("http.response.status_code", 200L, "error.code", "quota_exceeded"),
                exceptionEvent("io.yunxi.runtime.tenant.QuotaExceededException", "quota"))));
        assertThat(findings).anySatisfy(f -> {
            assertThat(f.code()).isEqualTo("QUOTA_OR_BUDGET_EXCEEDED");
            assertThat(f.location()).isEqualTo("QUOTA");
            assertThat(f.evidenceSpanIds()).contains("http1");
        });
    }

    @Test
    void modelTimeoutAndResilienceCircuitAndTenantInactiveDetected() {
        var timeout = engine.evaluate(List.of(span("c1", "chat qwen", "agent", "ERROR",
                "timeout after 30s", Map.of(), List.of())));
        assertThat(timeout).anyMatch(f -> f.code().equals("MODEL_TIMEOUT_OR_UNREACHABLE")
                && f.location().equals("MODEL"));

        var circuit = engine.evaluate(List.of(span("c2", "chat qwen", "agent", "ERROR",
                "resilience circuit open: model:a", Map.of(), List.of())));
        assertThat(circuit).anyMatch(f -> f.code().equals("CIRCUIT_OR_FAILOVER"));

        var inactive = engine.evaluate(List.of(span("h1", "http.server POST", "http", "ERROR", "HTTP 423",
                Map.of("error.code", "tenant_not_serviceable", "http.response.status_code", 423L), List.of())));
        assertThat(inactive).anyMatch(f -> f.code().equals("TENANT_OR_APP_INACTIVE")
                && f.location().equals("PLATFORM"));
    }

    @Test
    void authMcpToolDatabaseAndFallbackRules() {
        assertThat(engine.evaluate(List.of(span("h", "http", "http", "ERROR", "HTTP 401",
                Map.of("error.code", "http_401"), List.of()))))
                .anyMatch(f -> f.code().equals("AUTH_REJECTED"));

        assertThat(engine.evaluate(List.of(span("t", "execute_tool mcp_search", "agent", "ERROR",
                "MCP connection refused", Map.of(), List.of()))))
                .anyMatch(f -> f.code().equals("MCP_TOOL_FAILURE") && f.location().equals("MCP_TOOL"));

        assertThat(engine.evaluate(List.of(span("d", "execute_tool query", "agent", "ERROR",
                "SQLTransientConnectionException: Hikari pool timeout", Map.of(),
                exceptionEvent("java.sql.SQLException", "pool timeout")))))
                .anyMatch(f -> f.code().equals("DB_POOL_OR_DB_ERROR") && f.location().equals("DATABASE"));

        var fallback = engine.evaluate(List.of(span("u", "invoke_agent unknown", "agent", "ERROR",
                "some opaque failure", Map.of(), List.of())));
        assertThat(fallback).isNotEmpty();
        assertThat(fallback).anyMatch(f -> f.code().equals("UNCLASSIFIED_FAILURE"));
    }
}
