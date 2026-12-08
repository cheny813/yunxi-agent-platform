package io.yunxi.app.shard;

/**
 * 分片关闭时的默认兜底解析器：本实例拥有全部 agent（{@code owns} 永真），行为等同现状（单机 / 全量布建）。
 *
 * <p>仅当 {@code yunxi.cluster.mode=standalone}（默认，{@code matchIfMissing}）时由装配图注入，保证
 * {@code AgentProvisioner} 始终能注入一个 {@link AgentShardResolver}；分片开启时由
 * {@link NacosBackedShardResolver} 取代本实现（经 {@code ConditionalOnProperty} 互斥）。</p>
 */
public class AllOwnsShardResolver implements AgentShardResolver {

    /** 恒返回 true：单机模式下本实例拥有全部 Agent。 */
    @Override
    public boolean owns(String agentId) {
        return true;
    }

    /** 恒返回 null：单机模式下无 owner 信息，调用方按 fail-open 本地兜底。 */
    @Override
    public String resolveOwnerInstanceKey(String agentId) {
        // 无 owner 信息：调用方 fail-open 本地兜底处理（不静默丢失请求、不 5xx）。
        return null;
    }
}
