package io.yunxi.app;

import jakarta.annotation.PreDestroy;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/**
 * 进程内 A2A server 索引，供 A2aController 按 agentId 路由 JSON-RPC 请求。
 *
 * <p>每个已注册的 yunxi Agent 对应一个由框架 YunxiA2aServer 构建的实例；A2A 协议语义完全由框架承担。</p>
 *
 * <p>支持两种注册（与框架 {@code AguiAgentRegistry.registerFactory} 同源思路，此处 yunxi 自管）：
 * <ul>
 *   <li>{@link #register(String, YunxiA2aServer)}：eager 单例（注册即构建并标记就绪）。</li>
 *   <li>{@link #registerFactory(String, Supplier)}：惰性工厂，首个 {@link #get(String)} 才构建并缓存（单节点单实例），避免启动期全量拉起 A2A server。</li>
 * </ul>
 * {@link #get(String)} 优先返回已就绪实例；缺失时回退工厂惰性构建并缓存，保证单节点单实例（不每次重建）。
 *
 * <p>驱逐先从索引移除（立即停止路由新请求），再延迟关闭旧实例：框架 close 会 shutdownNow 请求与事件消费线程，
 * 立即执行会打断仍在进行的 A2A SSE 流。宽限期有界，应用关闭时由 {@link #shutdown()} 收尾。</p>
 */
@Component
public class A2aServerRegistry {

    private static final long DEFAULT_CLOSE_GRACE_MILLIS = 10_000L;

    /** 已构建 A2A server 缓存：key 为 agentId，value 为框架 server 实例。 */
    private final Map<String, YunxiA2aServer> servers = new ConcurrentHashMap<>();
    /** 惰性构建工厂表：key 为 agentId，value 为 server 构建工厂。 */
    private final Map<String, Supplier<YunxiA2aServer>> factories = new ConcurrentHashMap<>();
    /** 等待延迟关闭的实例；应用关闭时统一强制关闭，避免泄漏框架线程池。 */
    private final Set<PendingClose> pendingCloses = ConcurrentHashMap.newKeySet();
    /** 单一守护线程调度延迟关闭，生命周期随应用关闭结束。 */
    private final ScheduledExecutorService closeScheduler;
    /** 延迟关闭的宽限期（毫秒）。 */
    private final long closeGraceMillis;

    /** 生产构造器：默认 10 秒宽限期。 */
    public A2aServerRegistry() {
        this(DEFAULT_CLOSE_GRACE_MILLIS);
    }

    /** 仅用于测试缩短宽限期，不改变生产 API；Spring 只使用无参构造器。 */
    A2aServerRegistry(long closeGraceMillis) {
        this.closeGraceMillis = closeGraceMillis;
        ThreadFactory factory = new ThreadFactory() {
            private final AtomicInteger sequence = new AtomicInteger();

            @Override
            public Thread newThread(Runnable runnable) {
                Thread thread = new Thread(runnable, "yunxi-a2a-evict-close-" + sequence.incrementAndGet());
                thread.setDaemon(true);
                return thread;
            }
        };
        ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1, factory);
        scheduler.setRemoveOnCancelPolicy(true);
        this.closeScheduler = scheduler;
    }

    /** 按 agentId 注册一个 A2A server 实例（覆盖同名，eager）。 */
    public void register(String agentId, YunxiA2aServer server) {
        servers.put(agentId, server);
    }

    /** 按 agentId 注册一个惰性工厂：首个 {@link #get(String)} 才构建并缓存（单节点单实例）。 */
    public void registerFactory(String agentId, Supplier<YunxiA2aServer> factory) {
        factories.put(agentId, factory);
    }

    /**
     * 按 agentId 驱逐已缓存的 A2A server 实例（保留工厂）。供 Agent 实例换装后调用：
     * 已缓存实例持有旧 Agent 引用，驱逐后下一个 A2A 请求经工厂基于新 Agent 惰性重建。
     *
     * <p>先从索引移除，再在宽限期后关闭旧实例，给在途 A2A 请求留出完成时间；
     * 宽限期内 {@link #get(String)} 不会再把请求路由到旧实例。</p>
     */
    public void evict(String agentId) {
        YunxiA2aServer removed = servers.remove(agentId);
        if (removed == null) {
            return;
        }
        PendingClose pending = new PendingClose(removed);
        pendingCloses.add(pending);
        try {
            closeScheduler.schedule(() -> {
                try {
                    pending.close();
                } finally {
                    pendingCloses.remove(pending);
                }
            }, closeGraceMillis, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            // 调度器已随应用关闭：不再排队，立即释放该实例。
            try {
                pending.close();
            } finally {
                pendingCloses.remove(pending);
            }
        }
    }

    /** 应用关闭：停止调度并立即关闭仍在索引中或等待延迟关闭的全部实例。 */
    @PreDestroy
    void shutdown() {
        closeScheduler.shutdownNow();
        pendingCloses.forEach(pending -> {
            try {
                pending.close();
            } finally {
                pendingCloses.remove(pending);
            }
        });
        servers.keySet().forEach(agentId -> {
            YunxiA2aServer server = servers.remove(agentId);
            if (server != null) {
                server.close();
            }
        });
    }

    /** 一次延迟关闭的唯一句柄：调度线程与关闭钩子并发时仅实际 close 一次。 */
    private static final class PendingClose {
        private final YunxiA2aServer server;
        private final AtomicBoolean closed = new AtomicBoolean();

        private PendingClose(YunxiA2aServer server) {
            this.server = server;
        }

        private void close() {
            if (closed.compareAndSet(false, true)) {
                server.close();
            }
        }
    }

    /**
     * 按 agentId 取出对应 A2A server；优先已就绪实例，缺失则惰性构建工厂结果并缓存；均未注册返回 {@code null}。
     * 并发下 {@code computeIfAbsent} 保证工厂至多构建一次（单节点单实例）。
     */
    public YunxiA2aServer get(String agentId) {
        YunxiA2aServer ready = servers.get(agentId);
        if (ready != null) {
            return ready;
        }
        Supplier<YunxiA2aServer> factory = factories.get(agentId);
        if (factory == null) {
            return null;
        }
        return servers.computeIfAbsent(agentId, id -> factory.get());
    }
}
