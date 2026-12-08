package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * A2A 执行资源生命周期：共享有界池由 Spring 统一持有，关闭时停机并拒绝新任务，
 * 每个 Agent server 不自建 unbounded cached pool（热装配/下线时泄漏）。
 */
class A2aExecutorProviderTest {

    @Test
    void exposesSingleSharedExecutor() {
        A2aExecutorProvider provider = new A2aExecutorProvider();

        assertSame(provider.executor(), provider.executor(), "所有 Agent server 必须共享同一个池");
    }

    @Test
    void shutdownStopsAcceptingTasks() throws Exception {
        A2aExecutorProvider provider = new A2aExecutorProvider();
        ExecutorService executor = provider.executor();

        provider.shutdown();

        assertTrue(executor.isShutdown(), "应用停止时须关闭池");
        assertTrue(executor.awaitTermination(2, TimeUnit.SECONDS), "空闲池须在超时内终止");
    }
}
