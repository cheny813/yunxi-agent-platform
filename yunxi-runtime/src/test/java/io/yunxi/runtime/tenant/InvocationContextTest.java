package io.yunxi.runtime.tenant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.yunxi.definition.TenantStatus;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * 统一调用上下文：入站身份事实的唯一真相源，及 TenantContext 兼容外观的委托一致性。
 */
class InvocationContextTest {

    @AfterEach
    void cleanUp() {
        InvocationContext.clear();
    }

    @Test
    void attachAndReadFullIdentity() {
        InvocationContext ctx = new InvocationContext(
                "tenant-a", TenantStatus.SUSPENDED, "user-1", "app-1", "trace-1",
                Map.of("sub", "user-1"));

        InvocationContext.attach(ctx);

        assertEquals(ctx, InvocationContext.current());
        assertEquals("user-1", InvocationContext.current().userId());
        assertEquals("app-1", InvocationContext.current().appId());
        assertEquals("trace-1", InvocationContext.current().traceId());
    }

    @Test
    void authClaimsIsImmutable() {
        InvocationContext ctx = new InvocationContext(
                "t", TenantStatus.ACTIVE, "u", "a", null, Map.of("k", "v"));

        assertThrows(UnsupportedOperationException.class,
                () -> ctx.authClaims().put("other", "v"));
    }

    @Test
    void withContextPropagatesAcrossSchedulerSwitch() {
        InvocationContext ctx = new InvocationContext(
                "tenant-b", TenantStatus.ACTIVE, "user-2", "app-2", "trace-2", Map.of());
        AtomicReference<InvocationContext> seen = new AtomicReference<>();

        InvocationContext.withContext(
                        Mono.fromCallable(() -> {
                            seen.set(InvocationContext.current());
                            return "ok";
                        }).subscribeOn(Schedulers.boundedElastic()),
                        ctx)
                .block();

        assertEquals(ctx, seen.get(), "完整身份须随订阅线程切换传播");
    }

    @Test
    void withContextClearsAfterTerminal() {
        InvocationContext ctx = new InvocationContext(
                "t", TenantStatus.ACTIVE, "u", "a", null, Map.of());

        InvocationContext.withContext(Mono.just("ok"), ctx).block();

        assertNull(InvocationContext.current(), "终止后当前线程 ThreadLocal 须清理");
    }

    @Test
    void tenantContextDelegatesIdentityFields() {
        InvocationContext.attach(new InvocationContext(
                "tenant-c", TenantStatus.ARCHIVED, "user-3", "app-3", "trace-3", Map.of()));

        assertEquals("tenant-c", TenantContext.current());
        assertEquals(TenantStatus.ARCHIVED, TenantContext.status());
    }

    @Test
    void tenantContextSetPreservesOtherIdentityFields() {
        InvocationContext.attach(new InvocationContext(
                "old", TenantStatus.ACTIVE, "user-4", "app-4", "trace-4", Map.of("k", "v")));

        TenantContext.set("new", TenantStatus.SUSPENDED);

        InvocationContext ctx = InvocationContext.current();
        assertEquals("new", ctx.tenantId());
        assertEquals(TenantStatus.SUSPENDED, ctx.tenantStatus());
        assertEquals("user-4", ctx.userId(), "set(tenant,status) 不得抹掉已有 userId");
        assertEquals("app-4", ctx.appId());
        assertEquals("trace-4", ctx.traceId());
        assertEquals(Map.of("k", "v"), ctx.authClaims());
    }

    @Test
    void tenantContextWithTenantPropagatesFullIdentity() {
        InvocationContext.attach(new InvocationContext(
                "tenant-d", TenantStatus.ACTIVE, "user-5", "app-5", "trace-5", Map.of()));
        AtomicReference<InvocationContext> seen = new AtomicReference<>();

        TenantContext.withTenant(
                        Mono.fromCallable(() -> {
                            seen.set(InvocationContext.current());
                            return "ok";
                        }).subscribeOn(Schedulers.boundedElastic()),
                        "tenant-d", TenantStatus.ACTIVE)
                .block();

        assertEquals("user-5", seen.get().userId(), "withTenant 须保留完整身份跨线程传播");
        assertEquals("app-5", seen.get().appId());
        assertEquals("trace-5", seen.get().traceId());
    }

    @Test
    void tenantContextClearClearsInvocationContext() {
        InvocationContext.attach(new InvocationContext(
                "t", TenantStatus.ACTIVE, "u", "a", null, Map.of()));

        TenantContext.clear();

        assertNull(InvocationContext.current());
    }
}
