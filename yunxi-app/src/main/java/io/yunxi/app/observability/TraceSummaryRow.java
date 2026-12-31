package io.yunxi.app.observability;

import io.yunxi.observability.TraceSummary;
import java.time.Instant;

/** 轨迹列表查询的概要列持久化投影（XML constructor resultMap 显式列序映射）。 */
public record TraceSummaryRow(String traceId, String tenantId, String userId, String sessionId,
        String createdAt, int spanCount, String status, int errorCount, long durationMs,
        String rootError, String entryName, String source) {

    /** 兼容旧 6 参构造。 */
    public TraceSummaryRow(String traceId, String tenantId, String userId, String sessionId,
            String createdAt, int spanCount) {
        this(traceId, tenantId, userId, sessionId, createdAt, spanCount, "OK", 0, 0L, "", "", "agent");
    }

    /** 转列表概要投影；created_at 为非法时刻时抛出解析异常，由调用方跳过坏行。 */
    public TraceSummary toSummary() {
        return new TraceSummary(traceId, userId, tenantId, sessionId,
                createdAt == null || createdAt.isBlank() ? null : Instant.parse(createdAt),
                spanCount, status, errorCount, durationMs, rootError, entryName, source);
    }
}
