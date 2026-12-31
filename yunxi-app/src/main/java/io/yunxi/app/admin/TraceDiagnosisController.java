package io.yunxi.app.admin;

import io.yunxi.app.AdminIdentityResolver;
import io.yunxi.app.diagnosis.DiagnosisResult;
import io.yunxi.app.diagnosis.DiagnosisService;
import io.yunxi.app.diagnosis.DiagnosisStore;
import io.yunxi.app.diagnosis.DiagnosisStoreRow;
import io.yunxi.definition.AdminCredential;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import io.yunxi.observability.TraceQuery;
import io.yunxi.observability.TraceStore;
import io.yunxi.observability.TraceSummary;
import io.yunxi.runtime.Json;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 轨迹 AI 诊断与问题中心控制面 API（只读事实 + 触发式诊断，不自动执行任何修复写操作）。
 *
 * <p>控制器位于 io.yunxi.app.admin 包，命中 AdminDataScopeAspect 切面；tenantId 显式必填并做控制器兜底校验。</p>
 */
@RestController
public class TraceDiagnosisController {

    public static final String AUDIT_TRACE_DIAGNOSIS = "diagnosis.trace.run";

    /** 问题中心单项：轨迹概要 + 最近一次诊断快照状态。 */
    public record DiagnosisProblemItem(
            String traceId,
            String userId,
            String tenantId,
            String sessionId,
            Instant createdAt,
            int spanCount,
            String status,
            int errorCount,
            long durationMs,
            String rootError,
            String entryName,
            String source,
            boolean diagnosed,
            String diagnosisMode,
            String problemLocation,
            String diagnosedAt) {
    }

    public record DiagnosisProblemPage(List<DiagnosisProblemItem> items, int count) {
    }

    private final DiagnosisService diagnosisService;
    private final TraceStore traceStore;
    private final DiagnosisStore diagnosisStore;
    private final AdminIdentityResolver identityResolver;
    private final ObjectProvider<AdminAuditSink> auditSinkProvider;

    public TraceDiagnosisController(DiagnosisService diagnosisService, TraceStore traceStore,
            DiagnosisStore diagnosisStore, AdminIdentityResolver identityResolver,
            ObjectProvider<AdminAuditSink> auditSinkProvider) {
        this.diagnosisService = diagnosisService;
        this.traceStore = traceStore;
        this.diagnosisStore = diagnosisStore;
        this.identityResolver = identityResolver;
        this.auditSinkProvider = auditSinkProvider;
    }

    /** 触发（或读取缓存的）轨迹 AI 诊断；LLM 失败时服务层返回 200 RULE_ONLY 降级结果。 */
    @PostMapping("/v1/admin/traces/{traceId}/diagnosis")
    public ResponseEntity<?> diagnose(@PathVariable String traceId,
            @RequestParam(name = "tenantId") String tenantId,
            @RequestParam(name = "forceRefresh", defaultValue = "false") boolean forceRefresh) {
        AdminCredential credential = identityResolver.current();
        if (tenantId == null || tenantId.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "tenantId 必填"));
        }
        if (!credential.canAccessTenant(tenantId.trim())) {
            throw new AccessDeniedException("无权访问该租户轨迹诊断: " + tenantId);
        }
        DiagnosisResult result = diagnosisService.diagnose(tenantId.trim(), traceId, forceRefresh);
        if (result == null) {
            return ResponseEntity.notFound().build();
        }

        AdminAuditSink sink = auditSinkProvider.getIfAvailable();
        if (sink != null) {
            Map<String, Object> payload = new HashMap<>();
            payload.put("mode", result.mode());
            payload.put("modelId", result.modelId());
            sink.emit(new AdminAuditEvent(Instant.now(), credential.username(), tenantId.trim(),
                    AUDIT_TRACE_DIAGNOSIS, traceId, "SUCCESS", payload));
        }
        return ResponseEntity.ok(result);
    }

    /** 问题中心列表：直接投影 yunxi_trace 失败轨迹，不建第二份问题事实表。 */
    @GetMapping("/v1/admin/diagnostics/problems")
    public ResponseEntity<?> problems(@RequestParam(name = "tenantId") String tenantId,
            @RequestParam(name = "status", required = false, defaultValue = "ERROR") String status,
            @RequestParam(name = "hasErrorOnly", required = false, defaultValue = "false") boolean hasErrorOnly,
            @RequestParam(name = "from", required = false) String from,
            @RequestParam(name = "to", required = false) String to,
            @RequestParam(name = "offset", defaultValue = "0") int offset,
            @RequestParam(name = "limit", defaultValue = "50") int limit) {
        AdminCredential credential = identityResolver.current();
        if (tenantId == null || tenantId.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "tenantId 必填"));
        }
        if (!credential.canAccessTenant(tenantId.trim())) {
            throw new AccessDeniedException("无权访问该租户问题中心: " + tenantId);
        }

        TraceQuery query;
        try {
            Instant fromTime = from == null || from.isBlank() ? null : Instant.parse(from);
            Instant toTime = to == null || to.isBlank() ? null : Instant.parse(to);
            String effectiveStatus = hasErrorOnly ? "" : status;
            query = new TraceQuery(tenantId.trim(), null, null, fromTime, toTime, offset, limit,
                    effectiveStatus, hasErrorOnly);
        } catch (IllegalArgumentException | DateTimeParseException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }

        List<TraceSummary> summaries = traceStore.query(query);
        List<String> traceIds = summaries.stream().map(TraceSummary::traceId).toList();
        List<DiagnosisStoreRow> rows = diagnosisStore.findSummaries(tenantId.trim(), traceIds);
        Map<String, DiagnosisStoreRow> byTrace = new HashMap<>();
        for (DiagnosisStoreRow row : rows) {
            byTrace.putIfAbsent(row.traceId(), row);
        }

        List<DiagnosisProblemItem> items = new ArrayList<>(summaries.size());
        for (TraceSummary summary : summaries) {
            DiagnosisStoreRow row = byTrace.get(summary.traceId());
            String problemLocation = row == null ? "" : extractLocation(row.resultJson());
            items.add(new DiagnosisProblemItem(summary.traceId(), summary.userId(), summary.tenantId(),
                    summary.sessionId(), summary.createdAt(), summary.spanCount(), summary.status(),
                    summary.errorCount(), summary.durationMs(), summary.rootError(), summary.entryName(),
                    summary.source(), row != null, row != null ? row.mode() : "", problemLocation,
                    row != null ? row.createdAt() : ""));
        }
        return ResponseEntity.ok(new DiagnosisProblemPage(items, items.size()));
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> handleDenied(AccessDeniedException e) {
        return ResponseEntity.status(403).body(Map.of("error", "access_denied",
                "message", e.getMessage() == null ? "forbidden" : e.getMessage()));
    }

    private static String extractLocation(String resultJson) {
        try {
            return Json.objectMapper().readTree(resultJson).path("problemLocation").asText("");
        } catch (RuntimeException e) {
            return "";
        }
    }
}
