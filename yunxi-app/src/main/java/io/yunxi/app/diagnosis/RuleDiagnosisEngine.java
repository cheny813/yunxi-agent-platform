package io.yunxi.app.diagnosis;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 确定性规则预诊断引擎：优先依据 span 状态、error.code、异常类型与 message 匹配已知故障模式，
 * 不依赖表面 HTTP 状态码（SSE 错误常被包装成 HTTP 200 传输成功）。
 */
public final class RuleDiagnosisEngine {

    /** 单条规则命中结果：location 为问题位置类别，evidenceSpanIds 指向真实 spanId。 */
    public record RuleFinding(String code, String location, String severity,
            String finding, List<String> evidenceSpanIds) {
    }

    /** 按固定优先级执行内置规则；未命中具体规则但存在 ERROR span 时输出兜底规则项。 */
    public List<RuleFinding> evaluate(List<Map<String, Object>> spans) {
        List<Map<String, Object>> safeSpans = spans == null ? List.of() : spans;
        Map<String, List<String>> matches = new LinkedHashMap<>();
        for (Map<String, Object> span : safeSpans) {
            if (span == null) continue;
            String id = text(span.get("spanId"));
            String name = text(span.get("name"));
            String source = text(span.get("source"));
            boolean isError = "ERROR".equals(text(span.get("status")));
            String desc = text(span.get("statusDescription"));
            Map<?, ?> attrs = span.get("attributes") instanceof Map<?, ?> map ? map : Map.of();
            String errCode = text(attrs.get("error.code"));
            Long httpStatus = attrs.get("http.response.status_code") instanceof Number n ? n.longValue() : null;
            String exceptionType = eventAttr(span, "exception.type");
            String exceptionMsg = eventAttr(span, "exception.message");
            String combined = (desc + " " + exceptionType + " " + exceptionMsg).toLowerCase(Locale.ROOT);

            if ("browser".equals(source) && (name.contains("error") || name.contains("rejection")
                    || !exceptionType.isBlank())) {
                add(matches, "BROWSER_JS_ERROR", id);
            }
            if ("quota_exceeded".equals(errCode) || "ai_budget_exceeded".equals(errCode)
                    || exceptionType.contains("QuotaExceededException") || exceptionType.contains("AiBudgetExceededException")
                    || (httpStatus != null && httpStatus == 429L) || desc.contains("Tenant quota exceeded")) {
                add(matches, "QUOTA_OR_BUDGET_EXCEEDED", id);
            }
            if ("tenant_not_serviceable".equals(errCode) || "application_not_serviceable".equals(errCode)
                    || (httpStatus != null && httpStatus == 423L)) {
                add(matches, "TENANT_OR_APP_INACTIVE", id);
            }
            if ("http_401".equals(errCode) || "http_403".equals(errCode)
                    || (httpStatus != null && (httpStatus == 401L || httpStatus == 403L))
                    || (isError && (combined.contains("unauthorized") || combined.contains("invalid api key")))) {
                add(matches, "AUTH_REJECTED", id);
            }
            if (isError && name.startsWith("chat ")
                    && (combined.contains("timeout") || combined.contains("timed out")
                    || combined.contains("connectexception") || combined.contains("deadline")
                    || combined.contains("connection refused"))) {
                add(matches, "MODEL_TIMEOUT_OR_UNREACHABLE", id);
            }
            if (combined.contains("resilience rejected model call") || combined.contains("resilience circuit open")) {
                add(matches, "CIRCUIT_OR_FAILOVER", id);
            }
            if (isError && name.startsWith("execute_tool")
                    && (combined.contains("mcp") || combined.contains("tool") || combined.contains("connection"))) {
                add(matches, "MCP_TOOL_FAILURE", id);
            }
            if (combined.contains("sqlexception") || combined.contains("hikari")
                    || combined.contains("jdbc") && isError) {
                add(matches, "DB_POOL_OR_DB_ERROR", id);
            }
        }

        List<RuleFinding> out = new ArrayList<>();
        addFinding(out, matches, "QUOTA_OR_BUDGET_EXCEEDED", "QUOTA", "检测到配额或预算超限拒绝（含 HTTP 200 内层错误）");
        addFinding(out, matches, "TENANT_OR_APP_INACTIVE", "PLATFORM", "租户或应用处于非服务状态（停用/锁定）");
        addFinding(out, matches, "AUTH_REJECTED", "AUTH", "认证或模型凭证鉴权失败（401/403）");
        addFinding(out, matches, "MODEL_TIMEOUT_OR_UNREACHABLE", "MODEL", "模型调用超时或端点网络不可达");
        addFinding(out, matches, "CIRCUIT_OR_FAILOVER", "MODEL", "韧性限流/熔断触发模型调用拒绝或故障转移");
        addFinding(out, matches, "MCP_TOOL_FAILURE", "MCP_TOOL", "MCP 或外部工具执行失败");
        addFinding(out, matches, "DB_POOL_OR_DB_ERROR", "DATABASE", "数据库连接池耗尽或数据库访问异常");
        addFinding(out, matches, "BROWSER_JS_ERROR", "BROWSER", "浏览器前端组件或脚本异常");

        if (out.isEmpty()) {
            for (Map<String, Object> span : safeSpans) {
                if (span != null && "ERROR".equals(text(span.get("status")))) {
                    out.add(new RuleFinding("UNCLASSIFIED_FAILURE", "UNKNOWN", "WARN",
                            "存在未归类错误节点：" + text(span.get("name")) + " "
                                    + text(span.get("statusDescription")), List.of(text(span.get("spanId")))));
                    break;
                }
            }
        }
        return out;
    }

    private static void addFinding(List<RuleFinding> out, Map<String, List<String>> matches,
            String code, String location, String finding) {
        List<String> ids = matches.get(code);
        if (ids != null && !ids.isEmpty()) {
            out.add(new RuleFinding(code, location, "HIGH", finding, List.copyOf(ids)));
        }
    }

    private static void add(Map<String, List<String>> matches, String code, String spanId) {
        List<String> list = matches.computeIfAbsent(code, k -> new ArrayList<>());
        if (!list.contains(spanId) && list.size() < 30) {
            list.add(spanId);
        }
    }

    private static String eventAttr(Map<String, Object> span, String key) {
        if (!(span.get("events") instanceof List<?> events)) {
            return "";
        }
        for (Object item : events) {
            if (item instanceof Map<?, ?> event && event.get("attributes") instanceof Map<?, ?> attrs) {
                String value = text(attrs.get(key));
                if (!value.isEmpty()) {
                    return value;
                }
            }
        }
        return "";
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
