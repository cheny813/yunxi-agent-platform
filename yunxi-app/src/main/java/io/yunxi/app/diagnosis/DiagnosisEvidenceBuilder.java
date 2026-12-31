package io.yunxi.app.diagnosis;

import io.yunxi.app.billing.LedgerTraceUsageProjection;
import io.yunxi.observability.TraceRecord;
import io.yunxi.observability.TraceSummaryProjector;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 诊断证据脱敏与截断：只向模型输出白名单指标与异常摘要，绝不输出 prompt 正文、密钥或认证头。 */
public final class DiagnosisEvidenceBuilder {

    /** 证据包、真实 spanId 集与缓存 hash。 */
    public record Evidence(Map<String, Object> payload, Set<String> spanIds, String traceHash) {
    }

    private static final Set<String> ALLOWED_ATTRS = Set.of(
            "gen_ai.operation.name", "gen_ai.request.model", "gen_ai.agent.name", "gen_ai.tool.name",
            "gen_ai.usage.input_tokens", "gen_ai.usage.output_tokens",
            "http.response.status_code", "error.code", "quota.type");

    public Evidence build(TraceRecord record) {
        List<Map<String, Object>> rawSpans = record.spans() == null ? List.of() : record.spans();
        Set<String> validIds = new HashSet<>();
        for (Map<String, Object> span : rawSpans) {
            if (span != null && span.get("spanId") != null) {
                validIds.add(String.valueOf(span.get("spanId")));
            }
        }

        List<Map<String, Object>> sorted = new ArrayList<>(rawSpans.stream().filter(s -> s != null).toList());
        sorted.sort(Comparator.comparingInt((Map<String, Object> s) -> priority(s))
                .thenComparingLong(s -> s.get("startEpochNanos") instanceof Number n ? n.longValue() : 0L));

        List<Map<String, Object>> cleanSpans = new ArrayList<>();
        for (int i = 0; i < Math.min(sorted.size(), 80); i++) {
            cleanSpans.add(cleanSpan(sorted.get(i)));
        }

        TraceSummaryProjector.Fields summary = TraceSummaryProjector.summarize(rawSpans);
        Map<String, Object> summaryMap = new LinkedHashMap<>();
        summaryMap.put("status", summary.status());
        summaryMap.put("errorCount", summary.errorCount());
        summaryMap.put("rootError", summary.rootError());

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("traceId", record.traceId());
        payload.put("summary", summaryMap);
        payload.put("spans", cleanSpans);
        return new Evidence(payload, Set.copyOf(validIds), computeHash(rawSpans));
    }

    /** 把按 traceId 关联到的账本模型 token 投影并入证据包（旁路只读事实，不改变 traceHash）。 */
    public Evidence withLedgerUsages(Evidence base, List<LedgerTraceUsageProjection> usages) {
        if (usages == null || usages.isEmpty()) {
            return base;
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < Math.min(usages.size(), 30); i++) {
            LedgerTraceUsageProjection u = usages.get(i);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("modelId", truncate(redact(u.modelId()), 200));
            row.put("inputTokens", u.inputTokens());
            row.put("outputTokens", u.outputTokens());
            rows.add(row);
        }
        Map<String, Object> payload = new LinkedHashMap<>(base.payload());
        payload.put("ledgerModelCalls", rows);
        return new Evidence(payload, base.spanIds(), base.traceHash());
    }

    private static int priority(Map<String, Object> span) {
        if ("ERROR".equals(String.valueOf(span.get("status")))) return 0;
        if ("io.yunxi.http".equals(String.valueOf(span.get("instrumentation")))) return 1;
        String name = String.valueOf(span.get("name"));
        if (name != null && name.startsWith("invoke_agent")) return 2;
        return 3;
    }

    private static Map<String, Object> cleanSpan(Map<String, Object> span) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("spanId", str(span.get("spanId")));
        out.put("parentSpanId", str(span.get("parentSpanId")));
        out.put("name", truncate(redact(str(span.get("name"))), 200));
        out.put("status", str(span.get("status")));
        String desc = redact(str(span.get("statusDescription")));
        if (!desc.isBlank()) {
            out.put("statusDescription", truncate(desc, 300));
        }
        out.put("source", str(span.get("source")));

        if (span.get("events") instanceof List<?> events) {
            for (Object item : events) {
                if (item instanceof Map<?, ?> event && event.get("attributes") instanceof Map<?, ?> attrs) {
                    String type = str(attrs.get("exception.type"));
                    String message = str(attrs.get("exception.message"));
                    if (!type.isBlank()) out.put("exceptionType", truncate(redact(type), 120));
                    if (!message.isBlank()) out.put("exceptionMessage", truncate(redact(message), 300));
                    break;
                }
            }
        }

        Map<String, Object> attrsOut = new LinkedHashMap<>();
        if (span.get("attributes") instanceof Map<?, ?> attrs) {
            for (String key : ALLOWED_ATTRS) {
                Object value = attrs.get(key);
                if (value instanceof String || value instanceof Number || value instanceof Boolean) {
                    attrsOut.put(key, value);
                }
            }
        }
        out.put("attributes", attrsOut);
        return out;
    }

    private static String computeHash(List<Map<String, Object>> spans) {
        StringBuilder builder = new StringBuilder();
        spans.stream().filter(s -> s != null)
                .map(s -> str(s.get("spanId")))
                .sorted()
                .forEach(builder::append);
        builder.append('|').append(spans.size()).append('|');
        long maxEnd = spans.stream().filter(s -> s != null && s.get("endEpochNanos") instanceof Number)
                .mapToLong(s -> ((Number) s.get("endEpochNanos")).longValue()).max().orElse(0L);
        builder.append(maxEnd);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(builder.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 32);
        } catch (Exception e) {
            return Integer.toHexString(builder.toString().hashCode());
        }
    }

    private static String redact(String text) {
        if (text == null || text.isEmpty()) return "";
        return text.replaceAll("sk-[A-Za-z0-9_-]{6,}", "****")
                .replaceAll("(?i)Bearer\\s+[A-Za-z0-9._~+/=-]+", "Bearer ****");
    }

    private static String truncate(String text, int max) {
        return text == null ? "" : (text.length() > max ? text.substring(0, max) : text);
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
