package io.yunxi.observability;

import java.time.Instant;

/**
 * 管理审计查询条件。
 *
 * <p>{@code tenantId} 强制非空：管理面查询必须带租户过滤，不提供跨租户无过滤的全量入口（即使管理员也不默认跨租户）。
 * 可选按 action / operator / 时间范围收窄；offset/limit 分页，limit 上限 200 防止无界扫描。</p>
 *
 * @param tenantId 归属租户（必填，空白即拒绝）
 * @param action 动作标识（可选）
 * @param operator 操作者（可选）
 * @param from 起始时间（含，可选）
 * @param to 截止时间（含，可选）
 * @param offset 偏移量（>=0）
 * @param limit 每页条数（1~200）
 */
public record AdminAuditQuery(
        String tenantId,
        String action,
        String operator,
        Instant from,
        Instant to,
        int offset,
        int limit) {

    /** 分页上限：防止管理端无界扫描。 */
    public static final int MAX_LIMIT = 200;

    /** 仅租户 + 分页的便捷构造；其余条件为空。 */
    public static AdminAuditQuery of(String tenantId, int offset, int limit) {
        return new AdminAuditQuery(tenantId, null, null, null, null, offset, limit);
    }

    /** 必填项与分页边界校验；from 晚于 to 时拒绝。 */
    public AdminAuditQuery {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId 必填，管理审计查询不允许跨租户全量");
        }
        if (offset < 0 || limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("分页参数非法: offset=" + offset + ", limit=" + limit);
        }
        if (from != null && to != null && from.isAfter(to)) {
            throw new IllegalArgumentException("时间范围非法: from 晚于 to");
        }
    }

    /** 定宽 ISO-8601 字符串形态的起始时间，供 SQL 按字符串列比较（与落库格式一致，字典序=时间序）。 */
    public String fromText() {
        return IsoTimestamps.fixedWidth(from);
    }

    /** 定宽 ISO-8601 字符串形态的截止时间。 */
    public String toText() {
        return IsoTimestamps.fixedWidth(to);
    }

    /** 判断事件是否命中本查询条件（不含分页，分页由实现统一处理）。 */
    public boolean matches(AdminAuditEvent event) {
        if (!tenantId.equals(event.tenantId())) {
            return false;
        }
        if (action != null && !action.equals(event.action())) {
            return false;
        }
        if (operator != null && !operator.equals(event.operator())) {
            return false;
        }
        if (from != null && event.at().isBefore(from)) {
            return false;
        }
        return to == null || !event.at().isAfter(to);
    }
}
