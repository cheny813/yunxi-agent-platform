package io.yunxi.runtime.tenant;

import io.micrometer.context.ThreadLocalAccessor;
import io.yunxi.definition.TenantStatus;

/**
 * 租户生命周期状态的 Reactor 传播 accessor。
 *
 * <p>与 {@link TenantContextAccessor} 成对：租户 id 与 status 必须一起跨线程传播，
 * 否则 fail-closed 判定（SUSPENDED/ARCHIVED 拒绝）在异步边界后会因 status 回退 ACTIVE 而失效——
 * 这在多租户集群下是越权风险。
 */
public final class TenantStatusAccessor implements ThreadLocalAccessor<TenantStatus> {

    /** 状态键，与 withTenant 的 contextWrite 保持一致。 */
    public static final String KEY = TenantContext.REACTOR_CONTEXT_STATUS_KEY;

    @Override
    public Object key() {
        return KEY;
    }

    @Override
    public TenantStatus getValue() {
        return TenantContext.status();
    }

    @Override
    public void setValue(TenantStatus value) {
        TenantContext.set(TenantContext.current(), value);
    }

    @Override
    public void reset() {
        TenantContext.clear();
    }
}
