package io.yunxi.app.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.yunxi.app.UserIdCaptureFilter;
import io.yunxi.runtime.ProtocolUserIdResolver;
import io.yunxi.runtime.tenant.InvocationContext;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** HTTP 传输层追踪 Filter 与 UserIdCaptureFilter 衔接测试。 */
class HttpTraceContextFilterTest {

    static OpenTelemetry sdkWithCapture(List<SpanData> sink) {
        SpanProcessor processor = new SpanProcessor() {
            @Override
            public boolean isStartRequired() {
                return false;
            }

            @Override
            public boolean isEndRequired() {
                return true;
            }

            @Override
            public void onStart(Context parentContext, io.opentelemetry.sdk.trace.ReadWriteSpan span) {
            }

            @Override
            public void onEnd(ReadableSpan span) {
                sink.add(span.toSpanData());
            }
        };
        SdkTracerProvider provider = SdkTracerProvider.builder().addSpanProcessor(processor).build();
        return OpenTelemetrySdk.builder().setTracerProvider(provider).build();
    }

    @Test
    void validUpstreamTraceparentContinuesTraceAndWritesHeadersBeforeChain() throws Exception {
        List<SpanData> spans = new CopyOnWriteArrayList<>();
        HttpTraceContextFilter filter = new HttpTraceContextFilter(
                sdkWithCapture(spans), new ActiveHttpSpanRegistry());

        String upstreamTrace = "0123456789abcdef0123456789abcdef";
        String upstreamSpan = "1111111111111111";
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/models");
        request.addHeader("traceparent", "00-" + upstreamTrace + "-" + upstreamSpan + "-01");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> {
            assertThat(((MockHttpServletResponse) res).getHeader("X-Yunxi-Trace-Id")).isEqualTo(upstreamTrace);
            assertThat(req.getAttribute(HttpTraceContextFilter.TRACE_ID_ATTR)).isEqualTo(upstreamTrace);
        });

        assertThat(spans).hasSize(1);
        SpanData http = spans.get(0);
        assertThat(http.getTraceId()).isEqualTo(upstreamTrace);
        assertThat(http.getParentSpanId()).isEqualTo(upstreamSpan);
        assertThat(http.getInstrumentationScopeInfo().getName()).isEqualTo("io.yunxi.http");
    }

    @Test
    void invalidAllZeroTraceparentStartsNewTraceAndMarks403AsError() throws Exception {
        List<SpanData> spans = new CopyOnWriteArrayList<>();
        HttpTraceContextFilter filter = new HttpTraceContextFilter(
                sdkWithCapture(spans), new ActiveHttpSpanRegistry());
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/models");
        request.addHeader("traceparent", "00-00000000000000000000000000000000-0000000000000000-01");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> ((MockHttpServletResponse) res).setStatus(403));

        assertThat(spans).hasSize(1);
        SpanData http = spans.get(0);
        assertThat(http.getTraceId()).isNotEqualTo("0".repeat(32));
        assertThat(http.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
        assertThat(http.getAttributes().get(AttributeKey.stringKey("error.code"))).isEqualTo("http_403");
    }

    @Test
    void excludedSelfObservabilityPathsDoNotCreateHttpSpan() throws Exception {
        List<SpanData> spans = new CopyOnWriteArrayList<>();
        HttpTraceContextFilter filter = new HttpTraceContextFilter(
                sdkWithCapture(spans), new ActiveHttpSpanRegistry());
        for (String path : new String[] {"/v1/admin/observability/browser-spans", "/actuator/health",
                "/v1/admin/traces", "/v1/admin/traces/abc123", "/v1/admin/diagnostics/problems"}) {
            filter.doFilter(new MockHttpServletRequest("GET", path), new MockHttpServletResponse(),
                    (req, res) -> { });
        }
        assertThat(spans).isEmpty();

        filter.doFilter(new MockHttpServletRequest("POST", "/v1/admin/traces/abc123/diagnosis"),
                new MockHttpServletResponse(), (req, res) -> { });
        assertThat(spans).hasSize(1);
    }

    @Test
    void asyncCompletionEndsSpanOnceAndPreservesPreMarkedError() throws Exception {
        List<SpanData> spans = new CopyOnWriteArrayList<>();
        ActiveHttpSpanRegistry registry = new ActiveHttpSpanRegistry();
        HttpTraceContextFilter filter = new HttpTraceContextFilter(sdkWithCapture(spans), registry);

        HttpServletRequest req = mock(HttpServletRequest.class);
        HttpServletResponse res = mock(HttpServletResponse.class);
        AsyncContext asyncContext = mock(AsyncContext.class);
        when(req.getRequestURI()).thenReturn("/api/chat");
        when(req.getMethod()).thenReturn("POST");
        when(req.isAsyncStarted()).thenReturn(true);
        when(req.getAsyncContext()).thenReturn(asyncContext);
        when(res.getStatus()).thenReturn(200);
        ArgumentCaptor<AsyncListener> listenerCaptor = ArgumentCaptor.forClass(AsyncListener.class);

        filter.doFilter(req, res, (r, s) -> {
            Span.current().setStatus(StatusCode.ERROR, "quota exceeded");
            Span.current().setAttribute("error.code", "quota_exceeded");
        });
        verify(asyncContext).addListener(listenerCaptor.capture());
        assertThat(spans).isEmpty();

        AsyncListener listener = listenerCaptor.getValue();
        listener.onComplete(new AsyncEvent(asyncContext));
        listener.onComplete(new AsyncEvent(asyncContext));

        assertThat(spans).hasSize(1);
        assertThat(spans.get(0).getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
        assertThat(spans.get(0).getAttributes().get(AttributeKey.stringKey("error.code")))
                .isEqualTo("quota_exceeded");
        assertThat(registry.size()).isZero();
    }

    @Test
    void userIdCaptureUsesHttpTraceIdAndStoresParentClaim() throws Exception {
        List<SpanData> spans = new CopyOnWriteArrayList<>();
        HttpTraceContextFilter httpFilter = new HttpTraceContextFilter(
                sdkWithCapture(spans), new ActiveHttpSpanRegistry());
        ProtocolUserIdResolver resolver = mock(ProtocolUserIdResolver.class);
        when(resolver.resolve(any(), any())).thenReturn("u1");
        UserIdCaptureFilter userFilter = new UserIdCaptureFilter(resolver, null, false, null);

        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/v1/chat");
        MockHttpServletResponse res = new MockHttpServletResponse();
        String[] seen = new String[2];
        httpFilter.doFilter(req, res, (r1, s1) -> userFilter.doFilter(r1, s1, (r2, s2) -> {
            seen[0] = InvocationContext.current().traceId();
            seen[1] = InvocationContext.current().authClaims()
                    .get(InvocationContext.CLAIM_OTEL_TRACEPARENT);
        }));

        assertThat(seen[0]).isEqualTo(res.getHeader("X-Yunxi-Trace-Id"));
        assertThat(seen[1]).contains(seen[0]);
    }
}
