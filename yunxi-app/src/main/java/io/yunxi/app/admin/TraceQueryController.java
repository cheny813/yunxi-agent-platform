package io.yunxi.app.admin;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.yunxi.observability.TraceQuery;
import io.yunxi.observability.TraceRecord;
import io.yunxi.observability.TraceReplayEvent;
import io.yunxi.observability.TraceReplayProjector;
import io.yunxi.observability.TraceStore;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import org.springframework.http.MediaType;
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

    private static final ObjectMapper JSON = new ObjectMapper();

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
            @RequestParam(name = "limit", defaultValue = "50") int limit,
            @RequestParam(name = "status", required = false, defaultValue = "") String status,
            @RequestParam(name = "hasErrorOnly", required = false, defaultValue = "false") boolean hasErrorOnly) {
        try {
            TraceQuery query = new TraceQuery(
                    tenantId, userId, sessionId, parseInstant(from), parseInstant(to), offset, limit,
                    status, hasErrorOnly);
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

    /**
     * 按 span 起始时间回放单条轨迹；只投影既有轨迹，不触发 Agent / 模型 / 工具执行。
     * 响应体为已完整生成的 SSE 文本，事件顺序与相对偏移由 {@link TraceReplayProjector} 决定。
     */
    @GetMapping(value = "/{traceId}/replay", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<?> replay(@PathVariable String traceId,
                                    @RequestParam(name = "tenantId") String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            return ResponseEntity.badRequest()
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(java.util.Map.of("error", "tenantId 必填"));
        }
        TraceRecord record = traceStore.read(traceId);
        if (record == null || !tenantId.equals(record.tenantId())) {
            return ResponseEntity.notFound().build();
        }
        java.util.List<TraceReplayEvent> events = TraceReplayProjector.project(record);
        StringBuilder body = new StringBuilder();
        for (TraceReplayEvent event : events) {
            body.append("event: span\nid: ")
                    .append(event.sequence())
                    .append("\ndata: ")
                    .append(json(event))
                    .append("\n\n");
        }
        body.append("event: done\ndata: ")
                .append(json(java.util.Map.of(
                        "traceId", traceId,
                        "status", "done",
                        "spanCount", events.size())))
                .append("\n\n");
        return ResponseEntity.ok()
                .contentType(new MediaType(MediaType.TEXT_EVENT_STREAM, StandardCharsets.UTF_8))
                .body(body.toString());
    }

    /** 将回放事件序列化为 JSON 文本，序列化失败转为内部错误。 */
    private static String json(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JacksonException e) {
            throw new IllegalStateException("轨迹回放事件序列化失败", e);
        }
    }

    /** 解析可选时间参数，空串按未指定处理。 */
    private static Instant parseInstant(String text) {
        return text == null || text.isBlank() ? null : Instant.parse(text);
    }
}
