package io.yunxi.app.config;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Redis 服务端拓扑门禁：仅当显式配置 Redis Cluster nodes（Redis Cluster 拓扑）时约束 database=0。
 *
 * <p>与 {@code yunxi.cluster.mode}（业务多实例集群）正交——单节点 Redis 跑业务集群是合法形态，
 * 门禁不干涉；Redis Cluster 只支持 db0，配置非 0 必须 fail-fast，禁止静默 SELECT 失败。
 */
class RedisClusterTopologyGuardianTest {

    @Test
    void noNodesMeansStandaloneRedisAnyDatabaseAllowed() {
        RedisClusterTopologyGuardian guardian = new RedisClusterTopologyGuardian();
        assertDoesNotThrow(() -> guardian.check(List.of(), 3));
    }

    @Test
    void blankNodeIsTreatedAsNoCluster() {
        RedisClusterTopologyGuardian guardian = new RedisClusterTopologyGuardian();
        assertDoesNotThrow(() -> guardian.check(List.of(""), 2));
    }

    @Test
    void clusterRejectsNonZeroDatabase() {
        RedisClusterTopologyGuardian guardian = new RedisClusterTopologyGuardian();
        assertThrows(IllegalStateException.class,
                () -> guardian.check(List.of("redis://127.0.0.1:7000"), 2));
    }

    @Test
    void clusterAcceptsDb0() {
        RedisClusterTopologyGuardian guardian = new RedisClusterTopologyGuardian();
        assertDoesNotThrow(() -> guardian.check(List.of("redis://127.0.0.1:7000"), 0));
    }

    @Test
    void multiNodeClusterAcceptsDb0() {
        RedisClusterTopologyGuardian guardian = new RedisClusterTopologyGuardian();
        assertDoesNotThrow(() -> guardian.check(
                List.of("redis://127.0.0.1:7000", "redis://127.0.0.1:7001", "redis://127.0.0.1:7002"), 0));
    }
}
