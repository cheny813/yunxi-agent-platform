package io.yunxi.runtime.tenant;

import io.micrometer.context.ThreadLocalAccessor;

/**
 * 把 {@link TenantContext} 的租户 ThreadLocal 注册为 Reactor 可传播上下文。
 *
 * <p>配合 {@code Hooks.enableAutomaticContextPropagation()} 与 {@code withTenant} 中的
 * {@code contextWrite}，租户可跨越 {@code publishOn}/{@code subscribeOn} 的线程切换自动恢复——
 * 这是集群多租户下的必需语义：否则异步边界后租户变 null，存储键空间退化为共享，造成跨租户串写。
 *
 * <p>key 与 {@link TenantContext#REACTOR_CONTEXT_KEY} 保持一致，避免写入/读取键不一致。
 */
public final class TenantContextAccessor implements ThreadLocalAccessor<String> {

    /** Reactor Context 与 ThreadLocalAccessor 共用的租户键。 */
    public static final String KEY = TenantContext.REACTOR_CONTEXT_KEY;

    @Override
    public Object key() {
        return KEY;
    }

    @Override
    public String getValue() {
        return TenantContext.current();
    }

    @Override
    public void setValue(String value) {
        TenantContext.set(value);
    }

    @Override
    public void reset() {
        TenantContext.clear();
    }
}
