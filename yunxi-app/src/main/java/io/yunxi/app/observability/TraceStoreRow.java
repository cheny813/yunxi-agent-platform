package io.yunxi.app.observability;

import io.yunxi.observability.TraceRecord;
import io.yunxi.observability.TraceSummaryProjector;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** 轨迹行的持久化投影：含 spans JSON 与由统一概要投影器计算的概要列。 */
public record TraceStoreRow(String traceId, String tenantId, String userId, String sessionId,
        String createdAt, String spansJson, int spanCount, String status, int errorCount,
        long durationMs, String rootError, String entryName, String source) {

    /** 兼容旧 7 参构造（默认概要）。 */
    public TraceStoreRow(String traceId, String tenantId, String userId, String sessionId,
            String createdAt, String spansJson, int spanCount) {
        this(traceId, tenantId, userId, sessionId, createdAt, spansJson, spanCount,
                "OK", 0, 0L, "", "", "agent");
    }

    /** 把轨迹记录与序列化后的 spans 转换为可落库行；概要字段由 TraceSummaryProjector 统一计算。 */
    public static TraceStoreRow from(TraceRecord record, String spansJson) {
        Instant createdAt = record.createdAt() == null ? Instant.now() : record.createdAt();
        List<Map<String, Object>> spans = record.spans() == null ? List.of() : record.spans();
        TraceSummaryProjector.Fields f = TraceSummaryProjector.summarize(spans);
        return new TraceStoreRow(
                record.traceId(),
                record.tenantId() == null ? "" : record.tenantId(),
                record.userId() == null ? "" : record.userId(),
                record.sessionId() == null ? "" : record.sessionId(),
                io.yunxi.observability.IsoTimestamps.fixedWidth(createdAt),
                spansJson, spans.size(), f.status(), f.errorCount(), f.durationMs(),
                f.rootError(), f.entryName(), f.source());
    }

    /** 把数据库行反序列化回轨迹记录；spans 由调用方传入。 */
    public TraceRecord toRecord(List<Map<String, Object>> spans) {
        return new TraceRecord(traceId, userId, tenantId, sessionId,
                createdAt == null || createdAt.isBlank() ? null : Instant.parse(createdAt), spans);
    }
}
