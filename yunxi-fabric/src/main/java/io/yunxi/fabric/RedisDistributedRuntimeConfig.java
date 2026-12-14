package io.yunxi.fabric;

import io.agentscope.extensions.redis.state.RedisAgentStateStore;
import io.agentscope.harness.agent.DistributedStore;
import io.agentscope.harness.agent.filesystem.remote.store.BaseStore;
import io.agentscope.harness.agent.sandbox.SandboxExecutionGuard;
import io.lettuce.core.AbstractRedisClient;
import io.lettuce.core.RedisClient;
import io.lettuce.core.cluster.RedisClusterClient;
import io.yunxi.runtime.DistributedRuntimeConfig;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 基于 Redis 的分布式运行时后端实现。
 *
 * <p>通过 AgentScope-Java 的 {@link DistributedStore} 组合能力（mixed-stores）装配：会话状态存储用
 * 框架原生的 {@link RedisAgentStateStore}（经 {@code .lettuceClient} 对接全局 Lettuce 工厂的 native
 * RedisClient），文件存储（工作区/MEMORY/RAG/技能）由外部统一 {@link BaseStore} 注入。
 *
 * <p>全局 {@code RedisConnectionFactory}（Spring Boot 默认 Lettuce，spring.data.redis.*）只服务于会话状态与
 * 分布式锁；文件存储不依赖 Redis，遵循"一个功能不同时依赖两个共享后端"的边界。</p>
 */
public class RedisDistributedRuntimeConfig implements DistributedRuntimeConfig {

    /** 组合式分布式存储：agentStateStore=RedisAgentStateStore，baseStore=外部注入。 */
    private final DistributedStore distributedStore;
    /** 文件存储后端（工作区/MEMORY/RAG/技能），由外部统一注入、不依赖 Redis。 */
    private final BaseStore sharedChunkStore;
    /** 基于全局 Lettuce 的跨实例沙箱执行守卫（防 last-write-wins）。 */
    private final RedisSandboxExecutionGuard sandboxGuard;
    /** 全局共享 Redis 模板（供并发计数守卫复用）。 */
    private final StringRedisTemplate redisTemplate;
    /** Redis 键前缀（供并发计数守卫复用）。 */
    private final String keyPrefix;

    /**
     * 构建分布式运行时后端：会话状态/锁对接全局共享 Redis 模板（由全局 LettuceConnectionFactory 支撑），
     * 文件存储由外部统一 {@link BaseStore} 注入，不引入任何 yunxi 自管的第二份客户端。
     *
     * @param redisTemplate 全局共享 StringRedisTemplate（必须挂载在全局 LettuceConnectionFactory 上）
     * @param keyPrefix Redis 键前缀
     * @param fileBaseStore 统一文件存储（s3/cos/local），不得为 null
     */
    public RedisDistributedRuntimeConfig(StringRedisTemplate redisTemplate, String keyPrefix, BaseStore fileBaseStore) {
        RedisConnectionFactory cf = redisTemplate.getConnectionFactory();
        if (!(cf instanceof LettuceConnectionFactory lcf)) {
            throw new IllegalStateException(
                    "RedisDistributedRuntimeConfig requires a global LettuceConnectionFactory, but got: "
                            + (cf == null ? "null" : cf.getClass().getName()));
        }
        AbstractRedisClient nativeClient = lcf.getNativeClient();
        RedisAgentStateStore agentStateStore;
        if (nativeClient instanceof RedisClient rc) {
            agentStateStore = RedisAgentStateStore.builder().lettuceClient(rc).keyPrefix(keyPrefix).build();
        } else if (nativeClient instanceof RedisClusterClient rcc) {
            agentStateStore =
                    RedisAgentStateStore.builder().lettuceClusterClient(rcc).keyPrefix(keyPrefix).build();
        } else {
            throw new IllegalStateException(
                    "Unsupported Lettuce native client: " + nativeClient.getClass().getName());
        }

        // 文件存储统一由外部注入的 BaseStore 提供，不得为 null（一个功能不同时依赖两个共享后端）。
        BaseStore baseStore = java.util.Objects.requireNonNull(
                fileBaseStore, "fileBaseStore must not be null; inject the unified BaseStore bean");
        this.redisTemplate = redisTemplate;
        this.keyPrefix = keyPrefix;
        this.sandboxGuard = new RedisSandboxExecutionGuard(redisTemplate, keyPrefix + "sandbox:lock:");
        this.distributedStore = DistributedStore.builder()
                .agentStateStore(agentStateStore)
                .baseStore(baseStore)
                .sandboxExecutionGuard(this.sandboxGuard)
                .build();
        this.sharedChunkStore = baseStore;
    }

    /** 返回组合式分布式存储：agentStateStore=全局 Lettuce 的 RedisAgentStateStore，baseStore=外部统一注入。 */
    @Override
    public DistributedStore distributedStore() {
        return distributedStore;
    }

    /** 返回外部统一注入的 BaseStore（文件存储，不依赖 Redis）。 */
    @Override
    public BaseStore sharedChunkStore() {
        return sharedChunkStore;
    }

    /** 返回跨实例沙箱执行守卫（基于全局 Lettuce 的 Redis 分布式锁），防止多副本 last-write-wins 覆盖。 */
    @Override
    public SandboxExecutionGuard sandboxExecutionGuard() {
        return sandboxGuard;
    }

    /** 计数键前缀：并发许可与互斥锁分处不同键空间，避免互相干扰。 */
    private static final String COUNT_KEY_SUFFIX = "sandbox:count:";

    /**
     * 跨实例并发计数守卫：maxPermits=1 时退回互斥锁（沿用既有语义），>1 时返回 Redis 计数守卫。
     * 共享全局模板与同一键前缀家族，不私建客户端。
     */
    @Override
    public SandboxExecutionGuard sandboxExecutionGuard(int maxPermits) {
        if (maxPermits <= 1) {
            return sandboxGuard;
        }
        return new RedisCountingSandboxExecutionGuard(
                redisTemplate, keyPrefix + COUNT_KEY_SUFFIX, maxPermits, DEFAULT_LEASE_TTL_MS, DEFAULT_RETRY_MS);
    }

    /** 计数守卫默认租约 TTL（毫秒）。 */
    private static final long DEFAULT_LEASE_TTL_MS = 60_000L;
    /** 计数守卫默认重试间隔（毫秒）。 */
    private static final long DEFAULT_RETRY_MS = 100L;
}
