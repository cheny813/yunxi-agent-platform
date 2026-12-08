package io.yunxi.runtime.tenant;

import io.micrometer.context.ContextRegistry;
import io.yunxi.definition.TenantStatus;
import java.util.Map;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Hooks;
import reactor.core.publisher.Mono;

/**
 * 一次调用的完整身份与治理上下文：入站身份事实的唯一真相源。
 *
 * <p>{@link TenantContext} 作为门面并委托本对象——租户、用户、应用、追踪与认证声明同处一个不可变 record，
 * 避免出现两个 ThreadLocal 各持一半身份的双份真相。TenantStatus 随对象一起传播，
 * 保证 fail-closed 判定在 Reactor 异步边界后仍读到入站值而非回退 ACTIVE。
 *
 * <p>传播复用 Micrometer {@link ContextRegistry} + Reactor 自动上下文传播（与 TenantContext 同机制，
 * 集群多租户必需）：ThreadLocal 不随 {@code publishOn}/{@code subscribeOn} 跨线程，
 * {@link #withContext} 通过 {@code contextWrite} 把完整对象写入 Reactor Context，
 * 由 {@link InvocationContextAccessor} 在每个线程切换点恢复；终止时以 {@code doFinally(clear)}
 * 清理执行线程身份，防止线程池复用串租户（已知边界：外部线程取消时会清理取消线程身份）。
 *
 * <p>框架执行态（sessionId / agent 状态）另由框架 {@code RuntimeContext} 持有，二者按职责分用、
 * 不互相复制；Middleware 从框架 ctx 的 typed 属性包读取本对象作为身份入口。
 */
public record InvocationContext(
        /** 租户标识。 */
        String tenantId,
        /** 入站时观察到的租户状态，随对象传播以支撑 fail-closed 判定。 */
        TenantStatus tenantStatus,
        /** 终端用户标识。 */
        String userId,
        /** 调用方应用标识。 */
        String appId,
        /** 链路追踪标识。 */
        String traceId,
        /** 认证声明，key 为声明名、value 为声明值；构造时归一为不可变 Map。 */
        Map<String, String> authClaims) {

    /** Reactor Context 与 ThreadLocalAccessor 共用的完整身份键。 */
    public static final String REACTOR_CONTEXT_KEY = "yunxi.invocation.context";

    private static final ThreadLocal<InvocationContext> CURRENT = new ThreadLocal<>();

    static {
        ContextRegistry.getInstance().registerThreadLocalAccessor(new InvocationContextAccessor());
        Hooks.enableAutomaticContextPropagation();
    }

    /** 规范化：authClaims 不可变；status 缺省为 ACTIVE。 */
    public InvocationContext {
        authClaims = authClaims == null ? Map.of() : Map.copyOf(authClaims);
        tenantStatus = tenantStatus == null ? TenantStatus.ACTIVE : tenantStatus;
    }

    /** 当前调用身份；未绑定时为 null。 */
    public static InvocationContext current() {
        return CURRENT.get();
    }

    /** 入站入口绑定完整身份；null 等价清理。 */
    public static void attach(InvocationContext context) {
        if (context == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(context);
        }
    }

    /** 清理当前线程身份绑定。 */
    public static void clear() {
        CURRENT.remove();
    }

    /** 以当前 ThreadLocal 身份为基础，仅覆盖 tenant/status 后构造新对象（供 TenantContext 门面使用）。 */
    public static InvocationContext withTenantOverlay(String tenant, TenantStatus status) {
        InvocationContext current = current();
        return new InvocationContext(
                tenant,
                status,
                current == null ? null : current.userId(),
                current == null ? null : current.appId(),
                current == null ? null : current.traceId(),
                current == null ? Map.of() : current.authClaims());
    }

    /** 把完整身份写入 Flux 订阅链：跨线程传播 + 终止清理。 */
    public static <T> Flux<T> withContext(Flux<T> source, InvocationContext context) {
        if (source == null || context == null) {
            return source;
        }
        // doFinally 只清理"当前线程身份正是本次绑定"的情形：正常终止后执行线程不残留身份；
        // doFinally(clear) 在订阅链终止时清理执行线程身份，防止线程池复用串租户。
        // 已知边界：外部线程取消订阅时会在取消线程执行 clear；调用方应确保取消路径不持有敏感身份。
        return source
                .contextWrite(ctx -> ctx.put(REACTOR_CONTEXT_KEY, context))
                .doFinally(signal -> clear());
    }

    /** 把完整身份写入 Mono 订阅链：跨线程传播 + 终止清理同 Flux。 */
    public static <T> Mono<T> withContext(Mono<T> source, InvocationContext context) {
        if (source == null || context == null) {
            return source;
        }
        return source
                .contextWrite(ctx -> ctx.put(REACTOR_CONTEXT_KEY, context))
                .doFinally(signal -> clear());
    }
}
