package io.yunxi.app.admin;

import io.yunxi.app.AdminDataScopeGuard;
import io.yunxi.app.AdminIdentityResolver;
import io.yunxi.app.observability.TraceAggregator;
import io.yunxi.definition.AdminCredential;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 浏览器 OTel span 同源上报入口（已认证管理端）。
 *
 * <p>复用 /v1/admin/** 认证与 AdminDataScopeAspect 租户切面，另对最终归属租户做显式兜底校验；
 * 只接受强类型 DTO 字段并剥离敏感键，批量与频率均有上限，开关关闭时静默丢弃不制造报错噪声。</p>
 */
@RestController
@RequestMapping("/v1/admin/observability")
public class TraceBrowserIngestController {

    private static final int MAX_BATCH_SIZE = 100;
    private static final int MAX_BATCHES_PER_MINUTE = 120;

    private static final class Window {
        long windowStartMillis = System.currentTimeMillis();
        final AtomicInteger count = new AtomicInteger();
    }

    private final TraceAggregator traceAggregator;
    private final AdminIdentityResolver identityResolver;
    private final boolean enabled;
    private final String platformTenantId;
    private final Map<String, Window> rateWindows = new ConcurrentHashMap<>();

    public TraceBrowserIngestController(TraceAggregator traceAggregator,
            AdminIdentityResolver identityResolver,
            @Value("${yunxi.admin-observability.browser-ingest-enabled:true}") boolean enabled,
            @Value("${yunxi.billing.platform-tenant-id:yunxi-platform}") String platformTenantId) {
        this.traceAggregator = traceAggregator;
        this.identityResolver = identityResolver;
        this.enabled = enabled;
        this.platformTenantId = platformTenantId == null || platformTenantId.isBlank()
                ? "yunxi-platform" : platformTenantId;
    }

    @PostMapping("/browser-spans")
    public ResponseEntity<Map<String, Object>> ingest(@RequestBody BrowserSpanBatchRequest request) {
        AdminCredential credential = identityResolver.current();
        if (request == null || request.spans() == null) {
            return badRequest("spans must not be null");
        }
        int size = request.spans().size();
        if (size > MAX_BATCH_SIZE) {
            return badRequest("batch size exceeds limit: " + MAX_BATCH_SIZE);
        }
        if (!enabled) {
            return ResponseEntity.ok(Map.of("accepted", 0, "dropped", size));
        }
        if (!allowRate(credential.username())) {
            return ResponseEntity.status(429).body(Map.of("error", "rate_limited"));
        }

        String tenantHint = request.tenantId() == null ? "" : request.tenantId().trim();
        if (!tenantHint.isEmpty()) {
            if (!credential.canAccessTenant(tenantHint)) {
                throw new AccessDeniedException(AdminDataScopeGuard.deniedMessage(tenantHint));
            }
        } else if (!credential.canAccessTenant(platformTenantId)) {
            // 无平台运维域访问权的受限管理员未指定业务归属时静默丢弃自身页面噪声，不跨租户写入也不报 403。
            return ResponseEntity.ok(Map.of("accepted", 0, "dropped", size));
        }

        List<Map<String, Object>> cleaned = new ArrayList<>(size);
        for (BrowserSpanBatchRequest.BrowserSpanDto dto : request.spans()) {
            cleaned.add(toCleanMap(dto));
        }
        String reporter = credential.username();
        int accepted = traceAggregator.ingestExternalSpans(tenantHint, reporter, cleaned);
        return ResponseEntity.ok(Map.of("accepted", accepted, "dropped", Math.max(0, size - accepted)));
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> handleDenied(AccessDeniedException e) {
        return ResponseEntity.status(403).body(Map.of("error", "access_denied",
                "message", e.getMessage() == null ? "forbidden" : e.getMessage()));
    }

    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleUnreadable(
            org.springframework.http.converter.HttpMessageNotReadableException e) {
        return badRequest("invalid request body");
    }

    private static ResponseEntity<Map<String, Object>> badRequest(String message) {
        return ResponseEntity.badRequest().body(Map.of("error", "invalid_request", "message", message));
    }

    private boolean allowRate(String username) {
        String key = username == null ? "unknown" : username;
        Window window = rateWindows.computeIfAbsent(key, k -> new Window());
        synchronized (window) {
            long now = System.currentTimeMillis();
            if (now - window.windowStartMillis >= 60_000L) {
                window.windowStartMillis = now;
                window.count.set(0);
            }
            return window.count.incrementAndGet() <= MAX_BATCHES_PER_MINUTE;
        }
    }

    private static Map<String, Object> toCleanMap(BrowserSpanBatchRequest.BrowserSpanDto dto) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("traceId", dto.traceId());
        map.put("spanId", dto.spanId());
        map.put("parentSpanId", dto.parentSpanId());
        map.put("name", truncate(dto.name(), 200));
        map.put("status", dto.status());
        map.put("statusDescription", truncate(dto.statusDescription(), 500));
        map.put("startEpochNanos", dto.startEpochNanos() == null ? 0L : dto.startEpochNanos());
        map.put("endEpochNanos", dto.endEpochNanos() == null ? 0L : dto.endEpochNanos());
        map.put("instrumentation", "yunxi-admin-web");
        map.put("source", "browser");

        Map<String, Object> attrs = new LinkedHashMap<>();
        java.util.Set<String> allowedKeys = java.util.Set.of(
                "http.request.method", "http.method", "http.response.status_code", "http.status_code",
                "http.route", "http.target", "url.path", "error.type", "component.name", "vue.info", "app.version");
        if (dto.attributes() != null) {
            dto.attributes().forEach((key, value) -> {
                if (allowedKeys.contains(key) && attrs.size() < 20
                        && (value instanceof String || value instanceof Number || value instanceof Boolean)) {
                    String clean = value instanceof String s ? truncate(s, 300) : null;
                    if (clean != null && (key.equals("http.target") || key.equals("url.path"))) {
                        clean = clean.split("\\?")[0].split("#")[0];
                    }
                    attrs.put(key, value instanceof String ? clean : value);
                }
            });
        }
        map.put("attributes", attrs);
        List<Map<String, Object>> events = new ArrayList<>();
        if (dto.events() != null) {
            for (Map<String, Object> event : dto.events()) {
                if (events.size() >= 20 || event == null) continue;
                Map<String, Object> ev = new LinkedHashMap<>();
                ev.put("name", truncate(str(event.get("name")), 100));
                ev.put("epochNanos", event.get("epochNanos") instanceof Number n ? n.longValue() : 0L);
                Map<String, Object> evAttrs = new LinkedHashMap<>();
                if (event.get("attributes") instanceof Map<?, ?> rawAttrs) {
                    for (Map.Entry<?, ?> entry : rawAttrs.entrySet()) {
                        String k = String.valueOf(entry.getKey());
                        if ("exception.type".equals(k)) {
                            evAttrs.put(k, truncate(String.valueOf(entry.getValue()), 200));
                        } else if ("exception.message".equals(k)) {
                            evAttrs.put(k, truncate(String.valueOf(entry.getValue()), 500));
                        } else if ("exception.stacktrace".equals(k)) {
                            evAttrs.put(k, truncate(String.valueOf(entry.getValue()), 1500));
                        }
                    }
                }
                ev.put("attributes", evAttrs);
                events.add(ev);
            }
        }
        map.put("events", events);
        return map;
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static String truncate(String value, int max) {
        if (value == null) return "";
        return value.length() > max ? value.substring(0, max) : value;
    }
}
