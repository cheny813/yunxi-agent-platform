package io.yunxi.app.admin;

import io.yunxi.observability.TraceQuery;
import io.yunxi.observability.TraceRecord;
import io.yunxi.observability.TraceStore;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 控制平面：轨迹查询（只读）。
 *
 * <p>红线：tenantId 必填，不提供跨租户无过滤全量入口。单条读取也要求 tenantId，
 * 读到记录后校验归属，不匹配返回 404（防越权枚举 traceId）。</p>
 */
@RestController
@RequestMapping("/v1/admin/traces")
public class TraceQueryController {

    private final TraceStore traceStore;

    public TraceQueryController(TraceStore traceStore) {
        this.traceStore = traceStore;
    }

    /** 按租户 + 可选条件分页查询轨迹（创建时间倒序）。 */
    @GetMapping
    public ResponseEntity<?> query(
            @RequestParam(name = "tenantId") String tenantId,
            @RequestParam(name = "userId", required = false) String userId,
            @RequestParam(name = "sessionId", required = false) String sessionId,
            @RequestParam(name = "from", required = false) String from,
            @RequestParam(name = "to", required = false) String to,
            @RequestParam(name = "offset", defaultValue = "0") int offset,
            @RequestParam(name = "limit", defaultValue = "50") int limit) {
        try {
            TraceQuery query = new TraceQuery(
                    tenantId, userId, sessionId, parseInstant(from), parseInstant(to), offset, limit);
            return ResponseEntity.ok(traceStore.query(query));
        } catch (IllegalArgumentException | DateTimeParseException e) {
            return ResponseEntity.badRequest().body(java.util.Map.of("error", e.getMessage()));
        }
    }

    /** 按 traceId 读取单条轨迹；tenantId 必填且须与记录归属一致，否则 404（防越权枚举）。 */
    @GetMapping("/{traceId}")
    public ResponseEntity<?> get(@PathVariable String traceId,
                                 @RequestParam(name = "tenantId") String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            return ResponseEntity.badRequest().body(java.util.Map.of("error", "tenantId 必填"));
        }
        TraceRecord record = traceStore.read(traceId);
        if (record == null || !tenantId.equals(record.tenantId())) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(record);
    }

    private static Instant parseInstant(String text) {
        return text == null || text.isBlank() ? null : Instant.parse(text);
    }
}
