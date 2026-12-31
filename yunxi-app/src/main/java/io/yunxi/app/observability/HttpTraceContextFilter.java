package io.yunxi.app.observability;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.opentelemetry.context.propagation.TextMapGetter;
import io.opentelemetry.context.propagation.TextMapSetter;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.yunxi.app.UserIdCaptureFilter;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * HTTP 传输层追踪边界：在 Spring Security 之前创建唯一 HTTP server span 并回写 trace 响应头。
 *
 * <p>把完整 server span 的 W3C traceparent 放入请求属性供身份过滤器写入 InvocationContext；
 * 异步请求由 AsyncListener 收尾，span 通过请求属性标记避免重复/异步 dispatch 重复建 span。</p>
 */
public class HttpTraceContextFilter implements jakarta.servlet.Filter {

    public static final String TRACE_ID_ATTR = "yunxi.otel.traceId";
    public static final String PARENT_TRACEPARENT_ATTR = "yunxi.otel.parentTraceparent";
    public static final String SPAN_CREATED_ATTR = "yunxi.otel.httpSpanCreated";
    public static final String TRACER_SCOPE = "io.yunxi.http";
    public static final String TRACE_ID_HEADER = "X-Yunxi-Trace-Id";

    private static final Pattern SINGLE_TRACE_DETAIL_PATH = Pattern.compile("^/v1/admin/traces/[^/]+$");

    private final OpenTelemetry openTelemetry;
    private final ActiveHttpSpanRegistry registry;

    public HttpTraceContextFilter(OpenTelemetry openTelemetry, ActiveHttpSpanRegistry registry) {
        this.openTelemetry = openTelemetry;
        this.registry = registry;
    }

    /** 与前端 ignoreUrls 语义一致：上报接口、健康探针与自观测只读查询不建 HTTP span。 */
    public static boolean shouldTrace(String path) {
        if (path == null || path.isBlank()) {
            return false;
        }
        if (path.equals("/actuator") || path.startsWith("/actuator/")) {
            return false;
        }
        if (path.startsWith("/v1/admin/observability/browser-spans")) {
            return false;
        }
        if (path.equals("/v1/admin/traces") || SINGLE_TRACE_DETAIL_PATH.matcher(path).matches()
                || path.startsWith("/v1/admin/traces/") && path.endsWith("/replay")) {
            return false;
        }
        return !path.equals("/v1/admin/diagnostics/problems");
    }

    @Override
    public void doFilter(ServletRequest servletRequest, ServletResponse servletResponse,
            FilterChain filterChain) throws ServletException, IOException {
        if (!(servletRequest instanceof HttpServletRequest request)
                || !(servletResponse instanceof HttpServletResponse response)
                || !shouldTrace(request.getRequestURI())
                || Boolean.TRUE.equals(request.getAttribute(SPAN_CREATED_ATTR))) {
            filterChain.doFilter(servletRequest, servletResponse);
            return;
        }

        Tracer tracer = openTelemetry.getTracer(TRACER_SCOPE);
        W3CTraceContextPropagator propagator = W3CTraceContextPropagator.getInstance();
        Context extracted = propagator.extract(Context.root(), request, new TextMapGetter<HttpServletRequest>() {
            @Override
            public Iterable<String> keys(HttpServletRequest carrier) {
                return List.of("traceparent", "tracestate");
            }

            @Override
            public String get(HttpServletRequest carrier, String key) {
                return carrier.getHeader(key);
            }
        });

        String spanName = "http.server " + request.getMethod();
        Span span = tracer.spanBuilder(spanName)
                .setSpanKind(SpanKind.SERVER)
                .setParent(extracted)
                .setAttribute("http.request.method", request.getMethod())
                .setAttribute("url.path", request.getRequestURI())
                .startSpan();
        request.setAttribute(SPAN_CREATED_ATTR, Boolean.TRUE);

        SpanContext spanContext = span.getSpanContext();
        String traceId = spanContext.getTraceId();
        String spanId = spanContext.getSpanId();
        registry.register(spanId, span);

        // 必须在 doFilter 之前写入响应头，避免同步响应提交后写头失效。
        Map<String, String> carrier = new HashMap<>();
        propagator.inject(span.storeInContext(Context.root()), carrier,
                (map, key, value) -> map.put(key, value));
        response.setHeader("traceparent", carrier.get("traceparent"));
        response.setHeader(TRACE_ID_HEADER, traceId);
        request.setAttribute(TRACE_ID_ATTR, traceId);
        request.setAttribute(PARENT_TRACEPARENT_ATTR, carrier.get("traceparent"));

        AtomicBoolean ended = new AtomicBoolean(false);
        Runnable finish = () -> finishOnce(span, request, response, ended, registry);

        try {
            Scope scope = span.storeInContext(extracted != null ? extracted : Context.root()).makeCurrent();
            try (scope) {
                filterChain.doFilter(request, response);
            }
            if (request.isAsyncStarted()) {
                request.getAsyncContext().addListener(new AsyncListener() {
                    @Override
                    public void onComplete(AsyncEvent event) {
                        finish.run();
                    }

                    @Override
                    public void onTimeout(AsyncEvent event) {
                        span.setAttribute("http.async.timeout", true);
                        finish.run();
                    }

                    @Override
                    public void onError(AsyncEvent event) {
                        Throwable err = event.getThrowable();
                        if (err != null) {
                            span.recordException(err);
                        }
                        finish.run();
                    }

                    @Override
                    public void onStartAsync(AsyncEvent event) {
                    }
                });
            } else {
                finish.run();
            }
        } catch (ServletException | IOException | RuntimeException | Error e) {
            if (!isAlreadyError(span)) {
                span.setStatus(StatusCode.ERROR, e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                span.recordException(e);
            }
            if (response.getStatus() < 500) {
                response.setStatus(500);
            }
            finish.run();
            throw e;
        }
    }

    private static void finishOnce(Span span, HttpServletRequest request, HttpServletResponse response,
            AtomicBoolean ended, ActiveHttpSpanRegistry registry) {
        synchronized (span) {
            if (!ended.compareAndSet(false, true)) {
                return;
            }
            try {
                span.setAttribute("http.response.status_code", (long) response.getStatus());
                Object tenantAttr = request.getAttribute(UserIdCaptureFilter.TENANT_ID_ATTR);
                if (tenantAttr instanceof String tenant && !tenant.isBlank()) {
                    span.setAttribute("yunxi.tenant_id", tenant);
                }
                Object userAttr = request.getAttribute(UserIdCaptureFilter.USER_ID_ATTR);
                if (userAttr instanceof String user && !user.isBlank()) {
                    span.setAttribute("yunxi.user_id", user);
                }
                if (!isAlreadyError(span) && response.getStatus() >= 400) {
                    span.setStatus(StatusCode.ERROR, "HTTP " + response.getStatus());
                    Object codeAttr = request.getAttribute("yunxi.error.code");
                    String code = codeAttr instanceof String text && !text.isBlank()
                            ? text : "http_" + response.getStatus();
                    span.setAttribute("error.code", code);
                    if (response.getStatus() < 500) {
                        span.setAttribute("http.status_class", "4xx");
                    }
                }
            } finally {
                registry.remove(span.getSpanContext().getSpanId());
                span.end();
            }
        }
    }

    private static boolean isAlreadyError(Span span) {
        return span instanceof ReadableSpan readable
                && readable.toSpanData().getStatus().getStatusCode() == StatusCode.ERROR;
    }
}
