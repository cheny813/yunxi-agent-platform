package io.yunxi.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 轨迹概要状态/错误数计算与失败筛选语义测试。 */
class TraceSummaryStatusFilterTest {

    @Test
    void childErrorWithRecoveredRootIsPartialNotOverallFailure() {
        List<Map<String, Object>> spans = List.of(
                span("http-1", "HTTP POST", "OK", "", 100_000_000L, 500_000_000L, "http"),
                span("chat-1", "chat m", "ERROR", "circuit open", 150_000_000L, 200_000_000L, "agent"));

        TraceSummaryProjector.Fields f = TraceSummaryProjector.summarize(spans);
        assertThat(f.status()).isEqualTo("OK");
        assertThat(f.errorCount()).isEqualTo(1);
        assertThat(f.durationMs()).isEqualTo(400L);

        TraceRecord record = new TraceRecord("t", "u", "tenant", "s", Instant.now(), spans);
        TraceQuery defaultQuery = new TraceQuery("tenant", null, null, null, null, 0, 50);
        assertThat(defaultQuery.matches(record)).isTrue();
        assertThat(new TraceQuery("tenant", null, null, null, null, 0, 50, "ERROR", false).matches(record))
                .isFalse();
        assertThat(new TraceQuery("tenant", null, null, null, null, 0, 50, "", true).matches(record))
                .isTrue();
    }

    @Test
    void httpRootErrorMakesOverallStatusErrorWithRootErrorMessage() {
        List<Map<String, Object>> spans = List.of(
                Map.of("name", "http.server POST", "instrumentation", "io.yunxi.http", "source", "http",
                        "status", "ERROR", "statusDescription", "Tenant quota exceeded: DAILY_TOKEN",
                        "spanId", "1", "startEpochNanos", 1_000_000_000L, "endEpochNanos", 1_050_000_000L),
                span("chat-1", "chat m", "OK", "", 1_010_000_000L, 1_020_000_000L, "agent"));

        TraceSummaryProjector.Fields f = TraceSummaryProjector.summarize(spans);
        assertThat(f.status()).isEqualTo("ERROR");
        assertThat(f.errorCount()).isEqualTo(1);
        assertThat(f.rootError()).contains("Tenant quota exceeded");
        assertThat(f.durationMs()).isEqualTo(50L);
        assertThat(f.entryName()).isEqualTo("http.server POST");
    }

    @Test
    void legacyConstructorsAndQueryValidationRemainCompatible() {
        TraceSummary summary = new TraceSummary("t", "u", "tenant", "s", Instant.now(), 2);
        assertThat(summary.status()).isEqualTo("OK");
        assertThat(summary.errorCount()).isZero();

        TraceQuery legacy = new TraceQuery("tenant", null, null, null, null, 0, 10);
        assertThat(legacy.status()).isEmpty();
        assertThat(legacy.hasErrorOnly()).isFalse();
        assertThatThrownBy(() -> new TraceQuery("tenant", null, null, null, null, 0, 10, "INVALID", false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void inMemoryStoreFiltersByStatusAndHasErrorOnly() {
        InMemoryTraceStore store = new InMemoryTraceStore();
        store.record(new TraceRecord("ok-1", "u", "t", "s", Instant.now(), List.of(
                span("r", "invoke_agent", "OK", "", 0, 100, "agent"))));
        store.record(new TraceRecord("part-1", "u", "t", "s", Instant.now(), List.of(
                span("r", "invoke_agent", "OK", "", 0, 100, "agent"),
                span("c", "chat", "ERROR", "down", 0, 50, "agent"))));
        store.record(new TraceRecord("err-1", "u", "t", "s", Instant.now(), List.of(
                span("r", "invoke_agent", "ERROR", "boom", 0, 100, "agent"))));

        assertThat(store.query(new TraceQuery("t", null, null, null, null, 0, 50, "ERROR", false)))
                .extracting(TraceSummary::traceId).containsExactly("err-1");
        assertThat(store.query(new TraceQuery("t", null, null, null, null, 0, 50, "", true)))
                .extracting(TraceSummary::traceId).containsExactlyInAnyOrder("part-1", "err-1");
        assertThat(store.query(new TraceQuery("t", null, null, null, null, 0, 50, "OK", false)))
                .extracting(TraceSummary::traceId).containsExactlyInAnyOrder("ok-1", "part-1");
    }

    @Test
    void browserSpanCannotSpoofHttpRootAndRootlessNonBrowserDoesNotBecomeOverallFailure() {
        Map<String, Object> fakeBrowser = new java.util.HashMap<>(Map.of(
                "spanId", "fake1", "name", "fake-http", "status", "OK", "source", "browser",
                "instrumentation", "io.yunxi.http", "startEpochNanos", 1L, "endEpochNanos", 2L));
        Map<String, Object> realHttp = Map.of("spanId", "realhttp", "name", "http.server POST", "status", "ERROR",
                "statusDescription", "真实失败", "source", "http", "instrumentation", "io.yunxi.http",
                "startEpochNanos", 10L, "endEpochNanos", 20L);
        var fields = TraceSummaryProjector.summarize(List.of(fakeBrowser, realHttp));
        assertThat(fields.status()).isEqualTo("ERROR");
        assertThat(fields.rootError()).contains("真实失败");

        // 非纯浏览器但根未到的子错误：不误判为整体失败
        Map<String, Object> childErr = span("c9", "chat x", "ERROR", "boom", 1L, 2L, "agent");
        var partial = TraceSummaryProjector.summarize(List.of(childErr));
        assertThat(partial.status()).isEqualTo("OK");
        assertThat(partial.errorCount()).isEqualTo(1);
    }

    private static Map<String, Object> span(String id, String name, String status, String desc,
            long start, long end, String source) {
        return Map.of("spanId", id, "name", name, "status", status, "statusDescription", desc,
                "startEpochNanos", start, "endEpochNanos", end, "source", source,
                "instrumentation", source.equals("http") ? "io.yunxi.http" : "io.agentscope");
    }
}
