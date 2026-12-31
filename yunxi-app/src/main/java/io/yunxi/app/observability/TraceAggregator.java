package io.yunxi.app.observability;

import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.data.EventData;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.yunxi.observability.TraceRecord;
import io.yunxi.observability.TraceStore;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 多来源轨迹聚合器：把后端 Agent span、HTTP server span、直调模型 span 与浏览器上报 span 按 traceId 合并。
 *
 * <p>每条 trace 的 span 以 spanId 为键去重存放于独立状态对象；首刷（HTTP/根 span 结束）立即写全量快照，
 * 后续迟到或浏览器增量在完整集上合并后再写全量快照，避免整行 upsert 用半截 buffer 覆盖已落库集合。
 * 活跃状态保留 TTL 后才淘汰；冷状态/外部上报到达时先与存储中已有 span 求并集再落库。</p>
 */
public final class TraceAggregator implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(TraceAggregator.class);

    private static final Set<String> ACCEPTED_SCOPES = Set.of(
            "io.agentscope", "io.yunxi.http", "io.yunxi.model-call", "io.yunxi.trace");
    private static final int MAX_SPANS_PER_TRACE = 512;
    private static final int MAX_ACTIVE_TRACES = 1000;

    private static final class TraceState {
        final Map<String, Map<String, Object>> spansById = new LinkedHashMap<>();
        String serverTenantId = "";
        String contextTenantId = "";
        String hintTenantId = "";
        String dbTenantId = "";
        String userId = "";
        String dbUserId = "";
        String sessionId = "";
        String dbSessionId = "";
        String httpPath = "";
        boolean hasHttpSpan = false;
        boolean hasServerSpan = false;
        boolean hasInvokeAgent = false;
        boolean dbMerged = false;
        boolean everFlushed = false;
        long lastUpdateMillis;
        Instant createdAt;
        ScheduledFuture<?> pendingFlush;
    }

    private final TraceStore traceStore;
    private final long quietMillis;
    private final long ttlMillis;
    private final String defaultTenantId;
    private final String platformTenantId;
    private final Map<String, TraceState> states = new ConcurrentHashMap<>();
    private final ScheduledExecutorService scheduler;

    public TraceAggregator(TraceStore traceStore, long quietMillis, long ttlMillis,
            String defaultTenantId, String platformTenantId) {
        this.traceStore = traceStore;
        this.quietMillis = Math.max(0L, quietMillis);
        this.ttlMillis = Math.max(5_000L, ttlMillis);
        this.defaultTenantId = defaultTenantId == null || defaultTenantId.isBlank()
                ? "default" : defaultTenantId;
        this.platformTenantId = platformTenantId == null || platformTenantId.isBlank()
                ? "yunxi-platform" : platformTenantId;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "yunxi-trace-aggregator");
            thread.setDaemon(true);
            return thread;
        });
        long sweepPeriodMs = Math.min(Math.max(ttlMillis / 4, 1_000L), 15_000L);
        this.scheduler.scheduleAtFixedRate(this::evictExpiredStates,
                sweepPeriodMs, sweepPeriodMs, TimeUnit.MILLISECONDS);
    }

    /** OTel SDK SpanProcessor 回调入口：只接收已知 instrumentation scope，其他库 span 不混入管理端轨迹。 */
    public void onSpanEnd(ReadableSpan span) {
        String scopeName = span.getInstrumentationScopeInfo().getName();
        if (!ACCEPTED_SCOPES.contains(scopeName)) {
            return;
        }
        String traceId = span.getSpanContext().getTraceId();
        if (traceId == null || traceId.isBlank() || traceId.matches("0{32}")) {
            return;
        }
        SpanData data = span.toSpanData();
        Map<String, Object> map = fromSpanData(data);
        String spanId = (String) map.get("spanId");
        if (spanId == null || spanId.isEmpty()) {
            return;
        }

        io.yunxi.runtime.tenant.InvocationContext currentInvocation =
                io.yunxi.runtime.tenant.InvocationContext.current();
        TraceState state = states.computeIfAbsent(traceId, key -> newState());
        boolean rootBoundary;
        synchronized (state) {
            mergePersistedSpansIfNeeded(state, traceId);
            mergeServerMetadata(state, map, currentInvocation);
            if (state.spansById.size() < MAX_SPANS_PER_TRACE || state.spansById.containsKey(spanId)) {
                state.spansById.put(spanId, map);
            }
            state.lastUpdateMillis = System.currentTimeMillis();
            state.createdAt = earliestCreated(state, map);
            rootBoundary = "io.yunxi.http".equals(scopeName)
                    || "yunxi.invocation.root".equals(data.getName())
                    || ("invoke_agent".equals(attrString(map, "gen_ai.operation.name")) && !state.hasHttpSpan);
        }

        if (rootBoundary) {
            flushTrace(traceId);
        } else {
            boolean alreadyFlushed = state.everFlushed;
            if (alreadyFlushed) {
                if (quietMillis == 0L) {
                    flushTrace(traceId);
                } else {
                    scheduleQuietFlush(traceId, state);
                }
            }
        }
    }

    /**
     * 接收浏览器 span（已在控制器层鉴权与清洗），按 traceId 分组合并写入同一轨迹。
     * tenantHint 仅作归属提示，服务端已锁定的业务 tenantId 永不被其覆盖。
     */
    public int ingestExternalSpans(String tenantHint, String reporterUserId, List<Map<String, Object>> spans) {
        if (spans == null || spans.isEmpty()) {
            return 0;
        }
        Map<String, List<Map<String, Object>>> grouped = new HashMap<>();
        for (Map<String, Object> raw : spans) {
            if (raw == null) continue;
            Object traceObj = raw.get("traceId");
            Object spanObj = raw.get("spanId");
            String traceId = traceObj == null ? "" : String.valueOf(traceObj).toLowerCase(java.util.Locale.ROOT);
            String spanId = spanObj == null ? ""
                    : String.valueOf(spanObj).toLowerCase(java.util.Locale.ROOT);
            if (!traceId.matches("[0-9a-f]{32}") || traceId.matches("0{32}")
                    || !spanId.matches("[0-9a-f]{16}") || spanId.matches("0{16}")) {
                continue;
            }
            Map<String, Object> normalized = normalizeExternalSpan(raw);
            normalized.put("spanId", spanId);
            grouped.computeIfAbsent(traceId, k -> new ArrayList<>()).add(normalized);
        }

        int accepted = 0;
        for (Map.Entry<String, List<Map<String, Object>>> entry : grouped.entrySet()) {
            String traceId = entry.getKey();
            TraceState state = states.computeIfAbsent(traceId, key -> newState());
            boolean scheduleOnly;
            synchronized (state) {
                mergePersistedSpansIfNeeded(state, traceId);
                boolean wasFlushed = state.everFlushed;
                for (Map<String, Object> span : entry.getValue()) {
                    if (state.spansById.size() < MAX_SPANS_PER_TRACE || state.spansById.containsKey(span.get("spanId"))) {
                        state.spansById.put(String.valueOf(span.get("spanId")), span);
                    }
                }
                if (tenantHint != null && !tenantHint.isBlank()) {
                    state.hintTenantId = tenantHint.trim();
                }
                if (state.userId.isBlank() && reporterUserId != null) {
                    state.userId = reporterUserId;
                }
                state.lastUpdateMillis = System.currentTimeMillis();
                scheduleOnly = wasFlushed && quietMillis > 0L;
            }
            if (scheduleOnly) {
                scheduleQuietFlush(traceId, state);
            } else {
                flushTrace(traceId);
            }
            accepted += entry.getValue().size();
        }
        return accepted;
    }

    /** 同步把当前缓冲全量快照写入 TraceStore（同一 state 锁内完成，保证入队顺序与快照新旧一致）。 */
    public void flushTrace(String traceId) {
        TraceState state = states.get(traceId);
        if (state == null) {
            return;
        }
        synchronized (state) {
            TraceRecord record = buildRecord(traceId, state);
            state.everFlushed = true;
            traceStore.record(record);
        }
    }

    /** 定时过期清理入口：淘汰前先把未落库的合并快照写回存储，绝不静默丢弃缓冲 span。 */
    void evictExpiredStates() {
        evictExpiredStatesAt(System.currentTimeMillis());
    }

    void evictExpiredStatesAt(long now) {
        for (Map.Entry<String, TraceState> entry : new ArrayList<>(states.entrySet())) {
            TraceState state = entry.getValue();
            if (now - state.lastUpdateMillis <= ttlMillis) {
                continue;
            }
            synchronized (state) {
                if (now - state.lastUpdateMillis <= ttlMillis) {
                    continue;
                }
                if (state.pendingFlush != null) {
                    state.pendingFlush.cancel(false);
                }
                if (!state.spansById.isEmpty()) {
                    TraceRecord snapshot = buildRecord(entry.getKey(), state);
                    state.everFlushed = true;
                    traceStore.record(snapshot);
                }
            }
            states.remove(entry.getKey(), state);
        }
        if (states.size() > MAX_ACTIVE_TRACES) {
            List<Map.Entry<String, TraceState>> sorted = new ArrayList<>(states.entrySet());
            sorted.sort(Comparator.comparingLong(e -> e.getValue().lastUpdateMillis));
            int excess = states.size() - MAX_ACTIVE_TRACES;
            for (int i = 0; i < excess; i++) {
                TraceState state = sorted.get(i).getValue();
                String key = sorted.get(i).getKey();
                synchronized (state) {
                    if (state.pendingFlush != null) {
                        state.pendingFlush.cancel(false);
                    }
                    if (!state.spansById.isEmpty()) {
                        traceStore.record(buildRecord(key, state));
                    }
                }
                states.remove(key, state);
            }
        }
    }

    private void scheduleQuietFlush(String traceId, TraceState state) {
        synchronized (state) {
            if (state.pendingFlush != null) {
                state.pendingFlush.cancel(false);
            }
            state.pendingFlush = scheduler.schedule(() -> flushTrace(traceId), quietMillis, TimeUnit.MILLISECONDS);
        }
    }

    private void mergePersistedSpansIfNeeded(TraceState state, String traceId) {
        if (state.dbMerged) {
            return;
        }
        state.dbMerged = true;
        TraceRecord persisted = traceStore.read(traceId);
        if (persisted == null || persisted.spans() == null) {
            return;
        }
        for (Map<String, Object> existing : persisted.spans()) {
            Object id = existing.get("spanId");
            String key = id != null ? String.valueOf(id) : "legacy-" + state.spansById.size();
            state.spansById.putIfAbsent(key, new LinkedHashMap<>(existing));
        }
        state.dbTenantId = persisted.tenantId() == null ? "" : persisted.tenantId();
        state.dbUserId = persisted.userId() == null ? "" : persisted.userId();
        state.dbSessionId = persisted.sessionId() == null ? "" : persisted.sessionId();
        if (persisted.createdAt() != null) {
            state.createdAt = persisted.createdAt();
        }
    }

    private static TraceState newState() {
        TraceState state = new TraceState();
        state.createdAt = Instant.now();
        state.lastUpdateMillis = System.currentTimeMillis();
        return state;
    }

    private static void mergeServerMetadata(TraceState state, Map<String, Object> map,
            io.yunxi.runtime.tenant.InvocationContext invocation) {
        if (invocation != null && invocation.tenantId() != null && !invocation.tenantId().isBlank()) {
            state.contextTenantId = invocation.tenantId();
        }
        if (invocation != null && state.userId.isBlank()
                && invocation.userId() != null && !invocation.userId().isBlank()) {
            state.userId = invocation.userId();
        }
        String source = String.valueOf(map.getOrDefault("source", "agent"));
        if (!"browser".equals(source)) {
            state.hasServerSpan = true;
        }
        String instrumentation = String.valueOf(map.getOrDefault("instrumentation", ""));
        if ("io.yunxi.http".equals(instrumentation)) {
            state.hasHttpSpan = true;
        }
        String name = String.valueOf(map.getOrDefault("name", ""));
        if (name.startsWith("invoke_agent")) {
            state.hasInvokeAgent = true;
        }
        Object attrsObj = map.get("attributes");
        if (attrsObj instanceof Map<?, ?> attrs) {
            String tenant = str(attrs.get("yunxi.tenant_id"));
            if (!tenant.isBlank()) {
                state.serverTenantId = tenant;
            }
            String user = str(attrs.get("yunxi.user_id"));
            if (!user.isBlank()) {
                state.userId = user;
            }
            String session = str(attrs.get("session.id"));
            if (!session.isBlank()) {
                state.sessionId = session;
            }
            if ("io.yunxi.http".equals(instrumentation)) {
                state.httpPath = str(attrs.get("url.path"));
            }
        }
    }

    private static Instant earliestCreated(TraceState state, Map<String, Object> span) {
        Instant base = state.createdAt == null ? Instant.now() : state.createdAt;
        Object start = span.get("startEpochNanos");
        if (start instanceof Number n && n.longValue() > 0) {
            Instant fromSpan = Instant.ofEpochSecond(n.longValue() / 1_000_000_000L, n.longValue() % 1_000_000_000L);
            return fromSpan.isBefore(base) ? fromSpan : base;
        }
        return base;
    }

    private TraceRecord buildRecord(String traceId, TraceState state) {
        List<Map<String, Object>> spans = new ArrayList<>(state.spansById.values());
        spans.sort(Comparator.comparingLong(s -> s.get("startEpochNanos") instanceof Number n ? n.longValue() : Long.MAX_VALUE));

        boolean pureBrowser = !state.hasServerSpan;
        boolean controlPlaneHttp = !state.httpPath.isBlank() && state.httpPath.startsWith("/v1/admin/")
                && !state.hasInvokeAgent;
        String tenant;
        if (!state.serverTenantId.isBlank()) {
            tenant = state.serverTenantId;
        } else if (controlPlaneHttp) {
            tenant = platformTenantId;
        } else if (!state.contextTenantId.isBlank()) {
            tenant = state.contextTenantId;
        } else if (!state.dbTenantId.isBlank()) {
            tenant = state.dbTenantId;
        } else if (pureBrowser) {
            tenant = !state.hintTenantId.isBlank() ? state.hintTenantId
                    : (!state.dbTenantId.isBlank() ? state.dbTenantId : platformTenantId);
        } else {
            tenant = defaultTenantId;
        }

        String userId = !state.userId.isBlank() ? state.userId
                : (!state.dbUserId.isBlank() ? state.dbUserId : "");
        String sessionId = !state.sessionId.isBlank() ? state.sessionId
                : (!state.dbSessionId.isBlank() ? state.dbSessionId : "");
        return new TraceRecord(traceId, userId, tenant, sessionId,
                state.createdAt == null ? Instant.now() : state.createdAt, spans);
    }

    /** 把后端 OTel SpanData 转为统一 span map（含 events 异常堆栈与 statusDescription）。 */
    static Map<String, Object> fromSpanData(SpanData data) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("traceId", data.getTraceId());
        map.put("name", data.getName());
        map.put("spanId", data.getSpanContext().getSpanId());
        map.put("parentSpanId", data.getParentSpanContext().isValid()
                ? data.getParentSpanContext().getSpanId() : "");
        map.put("status", data.getStatus().getStatusCode().name());
        map.put("statusDescription", data.getStatus().getDescription() == null
                ? "" : data.getStatus().getDescription());
        map.put("startEpochNanos", data.getStartEpochNanos());
        map.put("endEpochNanos", data.getEndEpochNanos());
        map.put("instrumentation", data.getInstrumentationScopeInfo().getName());
        String scope = data.getInstrumentationScopeInfo().getName();
        map.put("source", switch (scope) {
            case "io.yunxi.http" -> "http";
            case "io.yunxi.model-call" -> "model-call";
            case "io.yunxi.trace" -> "bridge";
            default -> "agent";
        });
        map.put("attributes", toPlainAttributes(data.getAttributes()));

        List<Map<String, Object>> events = new ArrayList<>();
        for (EventData event : data.getEvents()) {
            Map<String, Object> ev = new LinkedHashMap<>();
            ev.put("name", event.getName());
            ev.put("epochNanos", event.getEpochNanos());
            ev.put("attributes", truncateEventAttributes(event.getAttributes()));
            events.add(ev);
        }
        map.put("events", events);
        return map;
    }

    private static Map<String, Object> toPlainAttributes(Attributes attrs) {
        Map<String, Object> out = new LinkedHashMap<>();
        attrs.forEach((key, value) -> out.put(key.getKey(), value));
        return out;
    }

    private static Map<String, Object> truncateEventAttributes(Attributes attrs) {
        Map<String, Object> out = new LinkedHashMap<>();
        attrs.forEach((key, value) -> {
            Object converted = value;
            if (value instanceof String text) {
                int max = switch (key.getKey()) {
                    case "exception.stacktrace" -> 2000;
                    case "exception.message" -> 1000;
                    default -> 500;
                };
                converted = text.length() > max ? text.substring(0, max) : text;
            }
            out.put(key.getKey(), converted);
        });
        return out;
    }

    private static Map<String, Object> normalizeExternalSpan(Map<String, Object> raw) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("traceId", String.valueOf(raw.get("traceId")).toLowerCase(java.util.Locale.ROOT));
        map.put("name", str(raw.get("name")).isEmpty() ? "browser.span" : str(raw.get("name")).substring(0, Math.min(200, str(raw.get("name")).length())));
        map.put("spanId", str(raw.get("spanId")));
        map.put("parentSpanId", str(raw.get("parentSpanId")));
        map.put("status", str(raw.get("status")).isEmpty() ? "UNSET" : str(raw.get("status")));
        map.put("statusDescription", str(raw.get("statusDescription")).substring(0, Math.min(500, str(raw.get("statusDescription")).length())));
        map.put("startEpochNanos", asLong(raw.get("startEpochNanos")));
        map.put("endEpochNanos", asLong(raw.get("endEpochNanos")));
        map.put("instrumentation", "yunxi-admin-web");
        map.put("source", "browser");
        map.put("attributes", raw.get("attributes") instanceof Map<?, ?> m ? new LinkedHashMap<>(toStringObjectMap(m)) : Map.of());
        map.put("events", raw.get("events") instanceof List<?> list ? sanitizeEvents(list) : List.of());
        return map;
    }

    private static List<Map<String, Object>> sanitizeEvents(List<?> list) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> m && out.size() < 20) {
                Map<String, Object> copy = new LinkedHashMap<>();
                copy.put("name", str(m.get("name")).substring(0, Math.min(100, str(m.get("name")).length())));
                copy.put("epochNanos", asLong(m.get("epochNanos")));
                if (m.get("attributes") instanceof Map<?, ?> attrs) {
                    Map<String, Object> cleanAttrs = new LinkedHashMap<>();
                    for (Map.Entry<?, ?> e : attrs.entrySet()) {
                        String key = String.valueOf(e.getKey());
                        if (key.startsWith("exception.")) {
                            String val = str(e.getValue());
                            int max = "exception.stacktrace".equals(key) ? 1500 : 500;
                            cleanAttrs.put(key, val.substring(0, Math.min(max, val.length())));
                        }
                    }
                    copy.put("attributes", cleanAttrs);
                } else {
                    copy.put("attributes", Map.of());
                }
                out.add(copy);
            }
        }
        return out;
    }

    private static Map<String, Object> toStringObjectMap(Map<?, ?> source) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : source.entrySet()) {
            Object value = entry.getValue();
            if (value instanceof String || value instanceof Number || value instanceof Boolean) {
                out.put(String.valueOf(entry.getKey()), value);
            }
        }
        return out;
    }

    private static long asLong(Object value) {
        return value instanceof Number n ? n.longValue() : 0L;
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static String attrString(Map<String, Object> span, String key) {
        return span.get("attributes") instanceof Map<?, ?> attrs ? str(attrs.get(key)) : "";
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
    }
}
