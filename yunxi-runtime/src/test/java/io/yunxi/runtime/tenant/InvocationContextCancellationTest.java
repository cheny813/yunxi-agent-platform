package io.yunxi.runtime.tenant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * 身份清理契约（已知边界）： Flux/Mono 终止时 doFinally(clear) 清理执行线程身份，
 * 防止线程池复用串租户。取消由外部线程触发时 doFinally 在取消线程执行——
 * 若取消方持有身份会被一并清理，这是 ThreadLocal 模型下 doFinally 终止清理的固有代价，
 * 调用方应确保取消路径不依赖跨 dispose 保留的身份。
 */
class InvocationContextCancellationTest {

    @Test
    void terminationClearsExecutionThreadIdentity() {
        InvocationContext bound = new InvocationContext(
                "bound", null, "bound-user", "bound-app", "trace-2", Map.of());

        Mono.fromCallable(() -> InvocationContext.current())
                .transform(mono -> InvocationContext.withContext(mono, bound))
                .block(Duration.ofSeconds(2));

        assertNull(InvocationContext.current(), "终止后执行线程身份须清理，防止串租户");
    }

    @Test
    void identityPropagatesAcrossSubscribeOn() {
        InvocationContext bound = new InvocationContext(
                "bound", null, "u", "app", "trace", Map.of());
        AtomicReference<String> seen = new AtomicReference<>();

        Mono.fromCallable(() -> {
                    InvocationContext current = InvocationContext.current();
                    return current == null ? null : current.tenantId();
                })
                .subscribeOn(Schedulers.parallel())
                .transform(mono -> InvocationContext.withContext(mono, bound))
                .doOnNext(seen::set)
                .block(Duration.ofSeconds(2));

        assertEquals("bound", seen.get(), "身份须跨 subscribeOn 线程切换传播");
    }

    @Test
    void cancellationClearsCallerIdentityAsKnownBoundary() {
        InvocationContext bound = new InvocationContext(
                "bound", null, "bound-user", null, null, Map.of());
        InvocationContext caller = new InvocationContext(
                "caller", null, "caller-user", null, null, Map.of());

        InvocationContext.attach(caller);
        try {
            Disposable disposable = InvocationContext.withContext(Flux.never(), bound).subscribe();
            disposable.dispose();

            assertNull(InvocationContext.current(),
                    "已知边界：取消在调用线程触发 doFinally，清理调用方身份");
        } finally {
            InvocationContext.clear();
        }
    }
}
