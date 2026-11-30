package io.yunxi.runtime.tenant;

import io.micrometer.context.ContextRegistry;
import io.yunxi.definition.TenantStatus;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Hooks;
import reactor.core.publisher.Mono;

/**
 * 租户上下文（ThreadLocal 持有 + Reactor Context 传播）。在四协议入口经
 * {@link TenantLifecycleService#admit(String)} 解析并绑定租户 {@code tenantId} 与 {@link TenantStatus}，
 * 供下游存储键空间 / 配额 / 准入闸门读取。
 *
 * <p><strong>Reactor 异步传播（集群多租户必需）</strong>：ThreadLocal 不随 {@code publishOn}/
 * {@code subscribeOn} 跨线程。本类在静态初始化时把租户 ThreadLocal 注册为 Micrometer
 * {@link TenantContextAccessor}，并启用 Reactor 自动上下文传播；{@link #withTenant} 系列通过
 * {@code contextWrite} 把租户写入 Reactor Context，Reactor 在每次线程切换时自动恢复 ThreadLocal。
 * 这样异步边界后的存储读点仍看到正确租户，避免键空间退化为共享造成跨租户串写。
 *
 * <p>入口既有同步 {@code set}/{@code clear} 仍保留（非响应式路径与测试使用）；
 * 响应式入口应统一用 {@code withTenant} 包裹，保证订阅链全程可传播、终止即清理。
 */
public final class TenantContext {

    /** Reactor Context 中租户 id 键，accessor 与 contextWrite 共用同一键。 */
    public static final String REACTOR_CONTEXT_KEY = "yunxi.tenant.id";
    /** Reactor Context 中租户生命周期状态键，与 id 一起跨线程传播以保证 fail-closed 语义。 */
    public static final String REACTOR_CONTEXT_STATUS_KEY = "yunxi.tenant.status";

    private static final ThreadLocal<String> CURRENT = new ThreadLocal<>();
    private static final ThreadLocal<TenantStatus> STATUS =
            ThreadLocal.withInitial(() -> TenantStatus.ACTIVE);

    static {
        // Reactor 自动上下文传播是全局但幂等的机制；只影响已注册的 ThreadLocal（本租户键），
        // 不改变其他异步链语义。注册 accessor 后 contextWrite 的租户即可跨线程恢复。
        ContextRegistry.getInstance().registerThreadLocalAccessor(new TenantContextAccessor());
        ContextRegistry.getInstance().registerThreadLocalAccessor(new TenantStatusAccessor());
        Hooks.enableAutomaticContextPropagation();
    }

    private TenantContext() {
    }

    /** 仅绑定租户 id，状态默认为 ACTIVE（测试/简单同步路径使用）。 */
    public static void set(String tenant) {
        set(tenant, TenantStatus.ACTIVE);
    }

    /** 绑定租户与已解析状态（入口闸门 admit 调用，携带 fail-closed 判定所需的 status）。 */
    public static void set(String tenant, TenantStatus status) {
        CURRENT.set(tenant);
        STATUS.set(status == null ? TenantStatus.ACTIVE : status);
    }

    /** 清理当前线程上的租户绑定；withTenant 终止时与入口 finally 均调用，防止线程池复用串租户。 */
    public static void clear() {
        CURRENT.remove();
        STATUS.remove();
    }

    /** 当前租户 id；Reactor 自动传播在异步边界恢复了 ThreadLocal，故此处直接读取即可。 */
    public static String current() {
        return CURRENT.get();
    }

    /** 当前租户生命周期状态；未绑定时默认 ACTIVE（fail-open）。 */
    public static TenantStatus status() {
        return STATUS.get();
    }

    /** 以 ACTIVE 状态把租户绑定到 Flux 订阅链。 */
    public static <T> Flux<T> withTenant(Flux<T> source, String tenant) {
        return withTenant(source, tenant, TenantStatus.ACTIVE);
    }

    /**
     * 把租户写入 Reactor Context：自动传播 hook 负责在每个线程切换点恢复 ThreadLocal，
     * doFinally 在终止线程上清理，兼顾传播与线程池复用安全。
     */
    public static <T> Flux<T> withTenant(Flux<T> source, String tenant, TenantStatus status) {
        if (tenant == null) {
            return source;
        }
        TenantStatus effective = status == null ? TenantStatus.ACTIVE : status;
        return source
                .contextWrite(ctx -> ctx.put(REACTOR_CONTEXT_KEY, tenant)
                        .put(REACTOR_CONTEXT_STATUS_KEY, effective))
                .doFinally(signal -> clear());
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
        TenantStatus effective = status == null ? TenantStatus.ACTIVE : status;
        return source
                .contextWrite(ctx -> ctx.put(REACTOR_CONTEXT_KEY, tenant)
                        .put(REACTOR_CONTEXT_STATUS_KEY, effective))
                .doFinally(signal -> clear());
    }
}
