package io.yunxi.app.config;

import jakarta.annotation.PostConstruct;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Redis 服务端拓扑门禁：仅当显式配置 {@code spring.data.redis.cluster.nodes}（Redis Cluster 拓扑）时，
 * 强制 {@code spring.data.redis.database=0}。
 *
 * <p>Redis Cluster 只支持 db0，且不允许 SELECT；若配置非 0，Lettuce 会在首次业务调用时报
 * {@code NOSELECT}，而多数消费方 fail-open 吞掉异常 → 治理静默失效。本门禁在启动期 fail-fast，
 * 把"静默失效"变成"明确拒绝启动"。</p>
 *
 * <p><strong>与 {@code yunxi.cluster.mode} 正交</strong>：后者是业务多实例集群开关，单节点 Redis 跑业务
 * 集群是合法形态；本门禁只管 Redis 服务端拓扑，不干涉业务集群开关（两层集群分离红线）。</p>
 */
@Component
public class RedisClusterTopologyGuardian {

    /** 显式配置的 cluster 节点；空列表或空白串表示单节点 Redis。 */
    private final List<String> clusterNodes;
    /** 配置的 database；Redis Cluster 下必须为 0。 */
    private final int database;

    /** 纯函数校验用（单测直接调 check），Spring 注入走两参构造器。 */
    public RedisClusterTopologyGuardian() {
        this(null, 0);
    }

    /** Spring 注入构造器。 */
    @Autowired
    public RedisClusterTopologyGuardian(
            @Value("${spring.data.redis.cluster.nodes:}") List<String> clusterNodes,
            @Value("${spring.data.redis.database:0}") int database) {
        this.clusterNodes = clusterNodes;
        this.database = database;
    }

    /** 上下文就绪后执行校验：无注入（纯函数单测）时跳过。 */
    @PostConstruct
    public void validate() {
        if (clusterNodes == null) {
            return;
        }
        check(clusterNodes, database);
    }

    /** 纯函数校验入口：空白节点视为未启用 Cluster，非 0 database 在 Cluster 下拒绝启动。 */
    public void check(List<String> nodes, int database) {
        boolean clusterConfigured = nodes != null
                && nodes.stream().anyMatch(n -> n != null && !n.isBlank());
        if (!clusterConfigured) {
            return;
        }
        if (database != 0) {
            throw new IllegalStateException(
                    "Redis Cluster supports only database 0, but spring.data.redis.database=" + database
                            + ". Redis Cluster rejects SELECT; set REDIS_DATABASE=0 or remove "
                            + "REDIS_CLUSTER_NODES to use a single-node Redis.");
        }
    }
}
