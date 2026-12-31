package io.yunxi.observability;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 轨迹概要纯函数投影器：从 spans 列表计算根终态状态、错误 span 数、耗时、根因摘要与入口名。
 *
 * <p>统一供内存存储与 JDBC 概要列写入共用，保证同一轨迹的概要口径一致。</p>
 */
public final class TraceSummaryProjector {

    /** 概要计算结果字段。 */
    public record Fields(String status, int errorCount, long durationMs,
            String rootError, String entryName, String source) {
    }

    private TraceSummaryProjector() {
    }

    /** 计算概要字段；status 仅表整体终态（OK/ERROR），errorCount 统计所有 ERROR span（含部分异常恢复场景）。 */
    public static Fields summarize(List<Map<String, Object>> spans) {
        if (spans == null || spans.isEmpty()) {
            return new Fields("OK", 0, 0L, "", "", "agent");
        }
        Map<String, Object> root = findRootSpan(spans);
        int errorCount = 0;
        long minStart = Long.MAX_VALUE;
        long maxEnd = Long.MIN_VALUE;
        Set<String> sources = new LinkedHashSet<>();

        for (Map<String, Object> span : spans) {
            if (span == null) {
                continue;
            }
            if ("ERROR".equals(text(span.get("status")))) {
                errorCount++;
            }
            Long start = number(span.get("startEpochNanos"));
            Long end = number(span.get("endEpochNanos"));
            if (start != null) {
                minStart = Math.min(minStart, start);
            }
            if (end != null) {
                maxEnd = Math.max(maxEnd, end);
            }
            String src = text(span.get("source"));
            sources.add(src.isEmpty() ? "agent" : src);
        }

        boolean pureBrowser = spans.stream()
                .allMatch(s -> s == null || "browser".equals(text(s.get("source"))));
        String status;
        if (root != null) {
            status = "ERROR".equals(text(root.get("status"))) ? "ERROR" : "OK";
        } else {
            status = pureBrowser && errorCount > 0 ? "ERROR" : "OK";
        }

        long durationMs = 0L;
        if (minStart != Long.MAX_VALUE && maxEnd != Long.MIN_VALUE && maxEnd >= minStart) {
            durationMs = (maxEnd - minStart) / 1_000_000L;
        }

        String rootError = "";
        if ("ERROR".equals(status) || errorCount > 0) {
            rootError = extractRootError(spans, root);
        }

        String entryName = text(root != null ? root.get("name") : spans.get(0).get("name"));
        if (entryName.length() > 200) {
            entryName = entryName.substring(0, 200);
        }
        String source = sources.size() == 1 ? sources.iterator().next() : "mixed";
        return new Fields(status, errorCount, durationMs, rootError, entryName, source);
    }

    /** 直接由 TraceRecord 构建完整列表概要投影。 */
    public static TraceSummary toSummary(TraceRecord record) {
        List<Map<String, Object>> spans = record.spans() == null ? List.of() : record.spans();
        Fields f = summarize(spans);
        return new TraceSummary(record.traceId(), record.userId(), record.tenantId(), record.sessionId(),
                record.createdAt(), spans.size(), f.status(), f.errorCount(), f.durationMs(),
                f.rootError(), f.entryName(), f.source());
    }

    private static Map<String, Object> findRootSpan(List<Map<String, Object>> spans) {
        for (Map<String, Object> span : spans) {
            if (span == null) continue;
            if (!"browser".equals(text(span.get("source")))
                    && ("io.yunxi.http".equals(text(span.get("instrumentation")))
                    || "http".equals(text(span.get("source"))))) {
                return span;
            }
        }
        for (Map<String, Object> span : spans) {
            if (span == null) continue;
            String name = text(span.get("name"));
            if (name.startsWith("invoke_agent") || name.equals("yunxi.invocation.root")) {
                return span;
            }
        }
        return null;
    }

    private static String extractRootError(List<Map<String, Object>> spans, Map<String, Object> root) {
        if (root != null && "ERROR".equals(text(root.get("status")))) {
            String desc = clean(text(root.get("statusDescription")));
            if (!desc.isEmpty()) return desc;
        }
        String fromEvent = exceptionMessage(spans);
        if (!fromEvent.isEmpty()) return fromEvent;
        for (Map<String, Object> span : spans) {
            if (span != null && "ERROR".equals(text(span.get("status")))) {
                String desc = clean(text(span.get("statusDescription")));
                if (!desc.isEmpty()) return desc;
            }
        }
        for (Map<String, Object> span : spans) {
            if (span != null && "ERROR".equals(text(span.get("status")))) {
                Object attrs = span.get("attributes");
                if (attrs instanceof Map<?, ?> map) {
                    String msg = clean(text(map.get("error.message")));
                    if (!msg.isEmpty()) return msg;
                    Object statusCode = map.get("http.response.status_code");
                    if (statusCode != null) return "HTTP " + statusCode;
                }
            }
        }
        for (Map<String, Object> span : spans) {
            Object attrs = span == null ? null : span.get("attributes");
            if (attrs instanceof Map<?, ?> map && map.get("http.response.status_code") instanceof Number code) {
                return "HTTP " + code.longValue();
            }
        }
        return root != null ? clean(text(root.get("name"))) : "ERROR";
    }

    private static String exceptionMessage(List<Map<String, Object>> spans) {
        for (Map<String, Object> span : spans) {
            if (span == null || !(span.get("events") instanceof List<?> events)) {
                continue;
            }
            for (Object item : events) {
                if (item instanceof Map<?, ?> event && event.get("attributes") instanceof Map<?, ?> attrs) {
                    String message = clean(text(attrs.get("exception.message")));
                    if (!message.isEmpty()) {
                        return message;
                    }
                }
            }
        }
        return "";
    }

    private static String clean(String raw) {
        if (raw == null) return "";
        String singleLine = raw.replaceAll("\\s+", " ").strip();
        return singleLine.length() > 500 ? singleLine.substring(0, 500) : singleLine;
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static Long number(Object value) {
        return value instanceof Number number ? number.longValue() : null;
    }
}
