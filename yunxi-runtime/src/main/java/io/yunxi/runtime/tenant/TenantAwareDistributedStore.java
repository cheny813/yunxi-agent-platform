package io.yunxi.runtime.tenant;

import io.agentscope.core.state.AgentStateStore;
import io.agentscope.harness.agent.DistributedStore;
import io.agentscope.harness.agent.filesystem.remote.store.BaseStore;
import io.agentscope.harness.agent.gateway.SessionTurnGate;
import io.agentscope.harness.agent.sandbox.SandboxExecutionGuard;
import io.agentscope.harness.agent.sandbox.snapshot.SandboxSnapshotSpec;
import io.yunxi.definition.TenantStorageMeter;

/**
 * 框架 {@link DistributedStore} 的租户感知装饰器（多租户轴的单一装配产物）。
 *
 * <p>仅对 {@link #agentStateStore()} / {@link #baseStore()} 做键空间隔离（前置 {@code tenant:{tid}}）；
 * 其余组件（sandbox 快照 / 执行护栏 / 会话轮换闸门）与租户键空间无关，直接委托透传，保持 YAGNI。
 *
 * <p>装配点唯一：仅由 {@code AgentConfigurer.configure} 在 {@code enabled=true} 时包裹，
 * {@code enabled=false} 时 {@code AgentConfigurer} 不包裹 → 返回原始 store 实例。
 * 透传的 {@link TenantStorageMeter} 在键空间边界做近似存储计量（fail-open，缺失则静默跳过）。
 */
public final class TenantAwareDistributedStore implements DistributedStore {

    /** 被装饰的底层分布式存储。 */
    private final DistributedStore delegate;
    /** 租户配置，决定是否启用键空间隔离。 */
    private final TenantConfig config;
    /** 存储计量钩子，透传给内层装饰器。 */
    private final TenantStorageMeter meter;

    /** 基于底层存储、租户配置与计量钩子构造装饰器。 */
    public TenantAwareDistributedStore(DistributedStore delegate, TenantConfig config, TenantStorageMeter meter) {
        this.delegate = delegate;
        this.config = config;
        this.meter = meter;
    }

    /** 返回带租户键空间隔离的状态存储装饰器。 */
    @Override
    public AgentStateStore agentStateStore() {
        return new TenantAwareAgentStateStore(delegate.agentStateStore(), config, meter);
    }

    /** 返回带租户键空间隔离的共享存储装饰器。 */
    @Override
    public BaseStore baseStore() {
        return new TenantAwareBaseStore(delegate.baseStore(), config, meter);
    }

    /** 沙箱快照与租户键空间无关，直接透传。 */
    @Override
    public SandboxSnapshotSpec sandboxSnapshotSpec() {
        return delegate.sandboxSnapshotSpec();
    }

    /** 沙箱执行护栏与租户键空间无关，直接透传。 */
    @Override
    public SandboxExecutionGuard sandboxExecutionGuard() {
        return delegate.sandboxExecutionGuard();
    }

    /** 会话轮次闸门与租户键空间无关，直接透传。 */
    @Override
    public SessionTurnGate sessionTurnGate() {
        return delegate.sessionTurnGate();
    }
}
