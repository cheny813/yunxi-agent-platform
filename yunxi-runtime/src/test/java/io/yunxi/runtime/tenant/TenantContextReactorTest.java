package io.yunxi.runtime.tenant;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 租户上下文在 Reactor 异步边界的传播与清理。
 * 集群 + 多租户下，入口解析的租户必须在 subscribeOn 切换线程后仍可读，且结束后 ThreadLocal 干净。
 */
class TenantContextReactorTest {

    @AfterEach
    void cleanUp() {
        TenantContext.clear();
    }

    @Test
    void withTenantPropagatesAcrossSchedulerSwitch() {
        AtomicReference<String> seen = new AtomicReference<>();

        TenantContext.withTenant(
                        Mono.fromCallable(() -> {
                            seen.set(TenantContext.current());
                            return "ok";
                        }).subscribeOn(Schedulers.boundedElastic()),
                        "tenant-a")
                .block();

        assertEquals("tenant-a", seen.get(), "租户须随订阅线程切换传播");
    }

    @Test
    void withTenantClearsThreadLocalAfterTerminalSignal() {
        Mono<String> source = Mono.fromCallable(() -> TenantContext.current());

        TenantContext.withTenant(source, "tenant-b").block();

        // withTenant 的 doFinally 应在终止后清理当前订阅线程上的 ThreadLocal。
        // boundedElastic 线程归还池后可能被复用，此处只断言当前调用线程干净。
        assertNull(TenantContext.current(), "终止后当前线程 ThreadLocal 须清理");
    }

    @Test
    void withTenantFluxPropagatesEachElement() {
        java.util.List<String> seen = new java.util.ArrayList<>();

        TenantContext.withTenant(
                        Flux.just(1, 2, 3)
                                .publishOn(Schedulers.boundedElastic())
                                .doOnNext(i -> seen.add(TenantContext.current())),
                        "tenant-c")
                .blockLast();

        assertEquals(java.util.List.of("tenant-c", "tenant-c", "tenant-c"), seen);
    }
}
