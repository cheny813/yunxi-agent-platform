package io.yunxi.app.observability;

import io.yunxi.observability.TraceSummary;
import java.time.Instant;

/** 轨迹列表行的持久化投影：不含 spans 正文，仅携带 span 计数（列表查询不逐页反序列化正文）。 */
public record TraceSummaryRow(String traceId, String tenantId, String userId, String sessionId,
        String createdAt, int spanCount) {

    /** 转列表投影；created_at 为非法时刻时抛出解析异常，由调用方按坏行跳过。 */
    public TraceSummary toSummary() {
        return new TraceSummary(traceId, userId, tenantId, sessionId,
                createdAt == null || createdAt.isBlank() ? null : Instant.parse(createdAt), spanCount);
    }
}
