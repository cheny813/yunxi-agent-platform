package io.yunxi.app.observability;

import io.yunxi.observability.TraceRecord;
import java.time.Instant;

/** 轨迹行的持久化投影：Instant 转字符串、spans 转 JSON 并携带 span 计数，供 Mapper 参数绑定。 */
public record TraceStoreRow(String traceId, String tenantId, String userId, String sessionId,
        String createdAt, String spansJson, int spanCount) {

    /** 把轨迹记录与序列化后的 spans 转换为可落库行；空字段规整为空串，时刻用定宽格式（字典序=时间序）。 */
    public static TraceStoreRow from(TraceRecord record, String spansJson) {
        Instant createdAt = record.createdAt() == null ? Instant.now() : record.createdAt();
        return new TraceStoreRow(
                record.traceId(),
                record.tenantId() == null ? "" : record.tenantId(),
                record.userId() == null ? "" : record.userId(),
                record.sessionId() == null ? "" : record.sessionId(),
                io.yunxi.observability.IsoTimestamps.fixedWidth(createdAt),
                spansJson,
                record.spans() == null ? 0 : record.spans().size());
    }

    /** 把数据库行反序列化回轨迹记录；spans 由调用方传入。 */
    public TraceRecord toRecord(java.util.List<java.util.Map<String, Object>> spans) {
        return new TraceRecord(traceId, userId, tenantId, sessionId,
                createdAt == null || createdAt.isBlank() ? null : Instant.parse(createdAt), spans);
    }
}
