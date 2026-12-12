package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** 验证 {@link A2aServerRegistry} 的 eager 注册、惰性工厂与 memoized get 语义。 */
class A2aServerRegistryTest {

    @Test
    void factoryBuildsOnceAndMemoizes() {
        A2aServerRegistry registry = new A2aServerRegistry();
        AtomicInteger calls = new AtomicInteger();
        YunxiA2aServer built = Mockito.mock(YunxiA2aServer.class);
        registry.registerFactory("a1", () -> {
            calls.incrementAndGet();
            return built;
        });
        // 未注册 id 返回 null
        assertNull(registry.get("missing"));
        // 首个 get 触发构建
        assertSame(built, registry.get("a1"));
        // 后续 get 命中缓存，不重复构建
        assertSame(built, registry.get("a1"));
        assertEquals(1, calls.get(), "工厂须仅构建一次（memoized）");
    }

    @Test
    void evictRebuildsFromCurrentFactory() {
        A2aServerRegistry registry = new A2aServerRegistry();
        YunxiA2aServer oldServer = Mockito.mock(YunxiA2aServer.class);
        YunxiA2aServer newServer = Mockito.mock(YunxiA2aServer.class);
        java.util.concurrent.atomic.AtomicReference<YunxiA2aServer> factoryResult =
                new java.util.concurrent.atomic.AtomicReference<>(oldServer);
        registry.registerFactory("a1", factoryResult::get);

        assertSame(oldServer, registry.get("a1"), "首次取用旧实例");
        // 先更新工厂（换装捕获新 agent），再驱逐缓存——与 AgentProvisioner.reprovisionSingleAgent 同序。
        factoryResult.set(newServer);
        registry.evict("a1");

        assertSame(newServer, registry.get("a1"), "驱逐后须从当前工厂重建，不返回旧 Agent 引用");
    }

    @Test
    void eagerRegistrationTakesPrecedenceOverFactory() {
        A2aServerRegistry registry = new A2aServerRegistry();
        YunxiA2aServer eager = Mockito.mock(YunxiA2aServer.class);
        YunxiA2aServer lazy = Mockito.mock(YunxiA2aServer.class);
        registry.registerFactory("a1", () -> lazy);
        registry.register("a1", eager);
        assertSame(eager, registry.get("a1"));
    }

    @Test
    void evictClosesRemovedServer() throws InterruptedException {
        // 测试用短宽限期，避免等待生产默认的 10 秒；用 latch 确定性等待关闭发生。
        A2aServerRegistry registry = new A2aServerRegistry(2_000L);
        YunxiA2aServer server = Mockito.mock(YunxiA2aServer.class);
        CountDownLatch closed = new CountDownLatch(1);
        Mockito.doAnswer(invocation -> {
            closed.countDown();
            return null;
        }).when(server).close();
        registry.register("a1", server);

        registry.evict("a1");

        assertNull(registry.get("a1"), "驱逐后须立即从索引移除，不再路由到旧实例");
        Mockito.verify(server, Mockito.never()).close();
        assertTrue(closed.await(5, TimeUnit.SECONDS), "宽限期后应关闭被驱逐实例");
        Mockito.verify(server).close();
    }
}
