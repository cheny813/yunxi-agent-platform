package io.yunxi.runtime.tenant;

import io.yunxi.definition.TenantStatus;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * 租户上下文委托外观：所有读写委托 {@link InvocationContext}。
 *
 * <p>本类提供 {@code set}/{@code current}/{@code status}/{@code withTenant}/{@code clear} 门面，
 * 身份事实由 {@link InvocationContext} 持有——tenant/user/app/trace/authClaims 同处
 * {@link InvocationContext} 一个不可变 record，避免两个 ThreadLocal 各持一半身份的双份真相。
 *
 * <p>入站入口（{@code UserIdCaptureFilter}）绑定完整 {@link InvocationContext} 后，本类读到的是同一份事实；
 * {@link #withTenant} 只覆盖 tenant/status，其余身份字段沿用当前绑定。Reactor 跨线程传播由
 * {@link InvocationContext} 的 Micrometer accessor 承担（集群多租户必需，否则异步边界后身份丢失）。
 */
public final class TenantContext {

    /** 租户 id 上下文键常量；Reactor 传播实际使用 InvocationContext 的统一键。 */
    public static final String REACTOR_CONTEXT_KEY = "yunxi.tenant.id";
    /** 租户状态上下文键常量；Reactor 传播实际使用 InvocationContext 的统一键。 */
    public static final String REACTOR_CONTEXT_STATUS_KEY = "yunxi.tenant.status";

    private TenantContext() {
    }

    /** 绑定租户与已解析状态；仅覆盖 tenant/status，保留当前身份的其余字段。 */
    public static void set(String tenant, TenantStatus status) {
        InvocationContext.attach(InvocationContext.withTenantOverlay(tenant, status));
    }

    /** 清理当前线程的身份绑定（委托 InvocationContext）。 */
    public static void clear() {
        InvocationContext.clear();
    }

    /** 当前租户 id；未绑定时返回 null。 */
    public static String current() {
        InvocationContext context = InvocationContext.current();
        return context == null ? null : context.tenantId();
    }

    /** 当前租户生命周期状态；未绑定时默认 ACTIVE（fail-open）。 */
    public static TenantStatus status() {
        InvocationContext context = InvocationContext.current();
        return context == null ? TenantStatus.ACTIVE : context.tenantStatus();
    }

    /** 以 ACTIVE 状态把租户绑定到 Flux 订阅链。 */
    public static <T> Flux<T> withTenant(Flux<T> source, String tenant) {
        return withTenant(source, tenant, TenantStatus.ACTIVE);
    }

    /** 把租户覆盖写入 Flux 订阅链的完整身份，跨线程传播 + 终止清理。 */
    public static <T> Flux<T> withTenant(Flux<T> source, String tenant, TenantStatus status) {
        if (tenant == null) {
            return source;
        }
        return InvocationContext.withContext(source, InvocationContext.withTenantOverlay(tenant, status));
    }

    /** 以 ACTIVE 状态把租户绑定到 Mono 订阅链。 */
    public static <T> Mono<T> withTenant(Mono<T> source, String tenant) {
        return withTenant(source, tenant, TenantStatus.ACTIVE);
    }

    /** Flux 版本的 Mono 同构实现。 */
    public static <T> Mono<T> withTenant(Mono<T> source, String tenant, TenantStatus status) {
        if (tenant == null) {
            return source;
        }
        return InvocationContext.withContext(source, InvocationContext.withTenantOverlay(tenant, status));
    }
}
