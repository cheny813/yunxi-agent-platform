package io.yunxi.observability;

import java.time.Instant;

/**
 * 轨迹查询条件：tenantId 强制非空（管理面查询红线），可选按 userId / sessionId / 时间范围收窄。
 *
 * @param tenantId 归属租户（必填）
 * @param userId 用户标识（可选）
 * @param sessionId 会话标识（可选）
 * @param from 起始时间（含，可选）
 * @param to 截止时间（含，可选）
 * @param offset 偏移量（>=0）
 * @param limit 每页条数（1~200）
 */
public record TraceQuery(
        String tenantId,
        String userId,
        String sessionId,
        Instant from,
        Instant to,
        int offset,
        int limit) {

    /** 分页上限，防止无界扫描。 */
    public static final int MAX_LIMIT = 200;

    /** 必填项与分页边界校验；from 晚于 to 时拒绝。 */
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
        return to == null || (record.createdAt() != null && !record.createdAt().isAfter(to));
    }

    /** 定宽 ISO-8601 字符串形态的起始时间，供 SQL 按字符串列比较（与落库格式一致，字典序=时间序）。 */
    public String fromText() {
        return IsoTimestamps.fixedWidth(from);
    }

    /** 定宽 ISO-8601 字符串形态的截止时间。 */
    public String toText() {
        return IsoTimestamps.fixedWidth(to);
    }
}
