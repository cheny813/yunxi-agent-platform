package io.yunxi.observability;

import java.time.Instant;

/**
 * 轨迹查询条件：tenantId 强制非空（管理面查询红线），可选按 userId / sessionId / 时间范围与状态收窄。
 *
 * @param status 整体终态过滤（空串=不过滤，OK/ERROR 精确匹配根终态）
 * @param hasErrorOnly true 时仅返回包含错误节点（errorCount > 0）的轨迹
 */
public record TraceQuery(
        String tenantId,
        String userId,
        String sessionId,
        Instant from,
        Instant to,
        int offset,
        int limit,
        String status,
        boolean hasErrorOnly) {

    /** 分页上限，防止无界扫描。 */
    public static final int MAX_LIMIT = 200;

    public TraceQuery {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId 必填，轨迹查询不允许跨租户全量");
        }
        if (offset < 0 || limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("分页参数非法: offset=" + offset + ", limit=" + limit);
        }
        if (from != null && to != null && from.isAfter(to)) {
            throw new IllegalArgumentException("时间范围非法: from 晚于 to");
        }
        status = status == null ? "" : status.trim();
        if (!status.isEmpty() && !"OK".equals(status) && !"ERROR".equals(status)) {
            throw new IllegalArgumentException("非法轨迹状态过滤: " + status);
        }
    }

    /** 兼容旧 7 参构造（不过滤状态）。 */
    public TraceQuery(String tenantId, String userId, String sessionId, Instant from, Instant to,
            int offset, int limit) {
        this(tenantId, userId, sessionId, from, to, offset, limit, "", false);
    }

    /** 判断记录是否命中条件（不含分页）。 */
    public boolean matches(TraceRecord record) {
        if (!tenantId.equals(record.tenantId())) {
            return false;
        }
        if (userId != null && !userId.equals(record.userId())) {
            return false;
        }
        if (sessionId != null && !sessionId.equals(record.sessionId())) {
            return false;
        }
        if (from != null && (record.createdAt() == null || record.createdAt().isBefore(from))) {
            return false;
        }
        if (to != null && (record.createdAt() == null || record.createdAt().isAfter(to))) {
            return false;
        }
        if (!status.isEmpty() || hasErrorOnly) {
            TraceSummaryProjector.Fields f = TraceSummaryProjector.summarize(record.spans());
            if (!status.isEmpty() && !status.equals(f.status())) {
                return false;
            }
            if (hasErrorOnly && f.errorCount() <= 0) {
                return false;
            }
        }
        return true;
    }

    /** 定宽 ISO-8601 字符串形态的起始时间，供 SQL 按字符串列比较。 */
    public String fromText() {
        return IsoTimestamps.fixedWidth(from);
    }

    /** 定宽 ISO-8601 字符串形态的截止时间。 */
    public String toText() {
        return IsoTimestamps.fixedWidth(to);
    }
}
