package io.yunxi.app.admin;

import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditQuery;
import io.yunxi.observability.AdminAuditSink;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 控制平面：管理操作审计查询（只读）。
 *
 * <p>红线：tenantId 必填，不提供跨租户无过滤全量入口。查询条件经 {@link AdminAuditQuery} 统一校验，
 * 非法参数（空租户、分页越界、时间倒置）返回 400。</p>
 */
@RestController
@RequestMapping("/v1/admin/audit")
public class AdminAuditQueryController {

    private final AdminAuditSink auditSink;

    public AdminAuditQueryController(AdminAuditSink auditSink) {
        this.auditSink = auditSink;
    }

    /** 按租户分页查询管理审计事件（时间倒序），可选 action/operator/时间范围过滤。 */
    @GetMapping
    public ResponseEntity<?> query(
            @RequestParam(name = "tenantId") String tenantId,
            @RequestParam(name = "action", required = false) String action,
            @RequestParam(name = "operator", required = false) String operator,
            @RequestParam(name = "from", required = false) String from,
            @RequestParam(name = "to", required = false) String to,
            @RequestParam(name = "offset", defaultValue = "0") int offset,
            @RequestParam(name = "limit", defaultValue = "50") int limit) {
        try {
            AdminAuditQuery query = new AdminAuditQuery(
                    tenantId, action, operator, parseInstant(from), parseInstant(to), offset, limit);
            List<AdminAuditEvent> rows = auditSink.query(query);
            return ResponseEntity.ok(rows);
        } catch (IllegalArgumentException | DateTimeParseException e) {
            return ResponseEntity.badRequest().body(java.util.Map.of("error", e.getMessage()));
        }
    }

    /** ISO-8601 时间解析；空串视为未提供。 */
    private static Instant parseInstant(String text) {
        return text == null || text.isBlank() ? null : Instant.parse(text);
    }
}
