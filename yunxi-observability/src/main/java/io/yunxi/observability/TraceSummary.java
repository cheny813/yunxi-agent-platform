package io.yunxi.observability;

import java.time.Instant;

/**
 * 可观测平面。轨迹列表项概要投影：不含 spans 正文。
 *
 * <p>{@code status} 为整体终态（OK/ERROR），{@code errorCount} 为所有 ERROR span 数，
 * 二者区分「整体失败」与「内部子节点失败但整体已恢复」。</p>
 */
public record TraceSummary(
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
        String source) {

    public TraceSummary {
        status = status == null || status.isBlank() ? "OK" : status;
        rootError = rootError == null ? "" : rootError;
        entryName = entryName == null ? "" : entryName;
        source = source == null || source.isBlank() ? "agent" : source;
    }

    /** 兼容旧 6 参构造（默认正常概要）。 */
    public TraceSummary(String traceId, String userId, String tenantId, String sessionId,
            Instant createdAt, int spanCount) {
        this(traceId, userId, tenantId, sessionId, createdAt, spanCount, "OK", 0, 0L, "", "", "agent");
    }
}
