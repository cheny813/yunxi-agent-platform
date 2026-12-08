package io.yunxi.runtime.tenant;

import io.yunxi.definition.QuotaType;

/**
 * 租户配额超限异常（fail-closed）：在 {@code TenantQuotaMiddleware#onAgent} 入口抛出，
 * 由 {@code TenantQuotaExceptionHandler} 统一映射为 HTTP 429。
 */
public class QuotaExceededException extends RuntimeException {

    /** 触发超限的租户标识。 */
    private final String tenantId;
    /** 超限的配额类型。 */
    private final QuotaType type;
    /** 被突破的配额上限值。 */
    private final long limit;

    /** 按租户、配额类型与上限值构造异常。 */
    public QuotaExceededException(String tenantId, QuotaType type, long limit) {
        super("Tenant quota exceeded: tenant=" + tenantId + " type=" + type + " limit=" + limit);
        this.tenantId = tenantId;
        this.type = type;
        this.limit = limit;
    }

    /** 返回触发超限的租户标识。 */
    public String getTenantId() {
        return tenantId;
    }

    /** 返回超限的配额类型。 */
    public QuotaType getType() {
        return type;
    }

    /** 返回被突破的配额上限值。 */
    public long getLimit() {
        return limit;
    }
}
