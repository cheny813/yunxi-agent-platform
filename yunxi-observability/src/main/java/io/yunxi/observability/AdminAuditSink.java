package io.yunxi.observability;

/** 控制面管理操作审计事件的排出口（与运行时 {@link AuditSink} 分离）。 */
public interface AdminAuditSink {
    /** 追加一条管理操作审计事件；实现须保证 fail-observable（失败显式告警，不静默丢弃）。 */
    void emit(AdminAuditEvent event);

    /**
     * 按租户 + 可选条件分页查询管理审计事件（时间倒序）。
     *
     * <p>tenantId 由 {@link AdminAuditQuery} 强制校验非空，实现不得提供跨租户全量查询。</p>
     */
    java.util.List<AdminAuditEvent> query(AdminAuditQuery query);
}
