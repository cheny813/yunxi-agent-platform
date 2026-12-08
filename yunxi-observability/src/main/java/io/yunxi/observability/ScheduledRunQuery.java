package io.yunxi.observability;

/**
 * 调度执行记录查询条件。
 *
 * <p>{@code tenantId} 强制非空：管理面查询必须带租户过滤，不提供跨租户无过滤的全量入口。
 * 可选按 agentId / status 收窄；offset/limit 分页，limit 上限 200 防止无界扫描。</p>
 *
 * @param tenantId 归属租户（必填，空白即拒绝）
 * @param agentId 被触发的 Agent（可选）
 * @param status 终态状态名（可选，如 OK / EXECUTION_ERROR）
 * @param offset 偏移量（>=0）
 * @param limit 每页条数（1~200）
 */
public record ScheduledRunQuery(
        String tenantId,
        String agentId,
        String status,
        int offset,
        int limit) {

    /** 分页上限：防止管理端无界扫描。 */
    public static final int MAX_LIMIT = 200;

    /** 仅租户 + 分页的便捷构造；其余条件为空。 */
    public static ScheduledRunQuery of(String tenantId, int offset, int limit) {
        return new ScheduledRunQuery(tenantId, null, null, offset, limit);
    }

    /** 必填项与分页边界校验。 */
    public ScheduledRunQuery {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId 必填，调度执行记录查询不允许跨租户全量");
        }
        if (offset < 0 || limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("分页参数非法: offset=" + offset + ", limit=" + limit);
        }
    }
}
