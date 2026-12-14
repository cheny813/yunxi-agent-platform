package io.yunxi.runtime;

import io.agentscope.harness.agent.DistributedStore;
import io.agentscope.harness.agent.filesystem.remote.store.BaseStore;
import io.agentscope.harness.agent.sandbox.SandboxExecutionGuard;

/**
 * 运行时平面。{@link AgentConfigurer} 在装配期所需的分布式运行时后端契约：{@link DistributedStore}
 * （状态持久化 + 跨实例 CAS）。
 *
 * <p>该接口放在运行时平面（即消费方），因此与提供具体实现的织面平面之间没有模块循环依赖；
 * 织面平面负责提供具体实现（内存版 / Redis 版）。接口应放在它被消费的位置。
 */
public interface DistributedRuntimeConfig {

    /** 返回 Agent 状态的分布式存储；单实例、非持久化部署下可为 {@code null}。 */
    DistributedStore distributedStore();

    /**
     * 返回 RAG 分块存储后端（框架共享存储抽象 {@link BaseStore}）。
     * 分布式部署为框架 Redis 实现，单机为内存实现；非空保证使 RAG 检索平面在任意部署形态下可存续。
     */
    BaseStore sharedChunkStore();

    /**
     * 沙箱执行并发守卫：跨实例互斥同一隔离键的执行槽，防止多副本 last-write-wins 覆盖。
     * 默认返回 {@code SandboxExecutionGuard.noop()}（无跨实例协调）；具体实现按部署形态覆盖：
     * cluster 模式返回基于全局 Redis 的分布式锁，standalone 返回进程内信号量。
     */
    default SandboxExecutionGuard sandboxExecutionGuard() {
        return SandboxExecutionGuard.noop();
    }

    /**
     * 沙箱执行并发守卫（带上限）：同一隔离键允许 {@code maxPermits} 个并发持有者，第 N+1 个阻塞。
     *
     * <p>缺省委托 {@link #sandboxExecutionGuard()}（互斥语义），由具体部署形态覆盖：standalone 用进程内
     * 计数信号量，cluster 用 Redis 计数租约。{@code maxPermits} 来自 AgentSpec.sandbox.maxConcurrentSandboxes，
     * 装配点未声明时按 1（串行化）传入。</p>
     */
    default SandboxExecutionGuard sandboxExecutionGuard(int maxPermits) {
        return sandboxExecutionGuard();
    }
}
