package io.yunxi.app;

import jakarta.annotation.PreDestroy;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * A2A 执行资源：应用级单一有界池，由 Spring 生命周期统一关闭。
 *
 * <p>Agent 可热装配/下线，若每个 {@link YunxiA2aServer} 自建 unbounded cached pool，
 * 每次热更新泄漏一个池（非守护线程阻止 JVM 退出）。共享有界池消除该泄漏，
 * 且容量上限防止单实例并发失控。</p>
 */
@Component
final class A2aExecutorProvider {

    private static final int POOL_SIZE = Math.max(4, Runtime.getRuntime().availableProcessors() * 2);

    private final ExecutorService executor;

    A2aExecutorProvider() {
        ThreadFactory factory = new ThreadFactory() {
            private final AtomicInteger sequence = new AtomicInteger();

            @Override
            public Thread newThread(Runnable runnable) {
                Thread thread = new Thread(runnable, "yunxi-a2a-" + sequence.incrementAndGet());
                thread.setDaemon(true);
                return thread;
            }
        };
        // blocking execute 在池上 blockLast() 独占线程；core 起步、max 可伸缩，
        // 保证 cancel / transport 不被在途请求占满 core 时排队饥饿；max 上限防止无界增长。
        this.executor = new ThreadPoolExecutor(
                POOL_SIZE, POOL_SIZE * 4, 60L, TimeUnit.SECONDS,
                new SynchronousQueue<>(), factory);
    }

    /** 所有 A2A server 共享的执行器。 */
    ExecutorService executor() {
        return executor;
    }

    /** 应用关闭时停机：拒绝新任务，宽限期内等待在途 A2A 执行完成。 */
    @PreDestroy
    void shutdown() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
