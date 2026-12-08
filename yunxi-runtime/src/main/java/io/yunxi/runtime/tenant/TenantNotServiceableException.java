package io.yunxi.runtime.tenant;

import io.yunxi.definition.TenantStatus;

/**
 * 租户不可服务异常。当租户处于 {@link TenantStatus#SUSPENDED} 或 {@link TenantStatus#ARCHIVED}
 * 时，四协议入口 {@link TenantLifecycleService#admit(String)} 抛出，用于 fail-closed 拒绝新建会话。
 */
public class TenantNotServiceableException extends RuntimeException {

    /** 被拒绝的租户标识。 */
    private final String tenantId;
    /** 判定时观察到的租户状态，决定不可服务的原因。 */
    private final TenantStatus status;

    /** 按租户标识与不可服务状态构造异常。 */
    public TenantNotServiceableException(String tenantId, TenantStatus status) {
        super("tenant '" + tenantId + "' is not serviceable (status=" + status + ")");
        this.tenantId = tenantId;
        this.status = status;
    }

    /** 返回被拒绝的租户标识。 */
    public String getTenantId() {
        return tenantId;
    }

    /** 返回判定时观察到的租户状态。 */
    public TenantStatus getStatus() {
        return status;
    }
}
