package io.yunxi.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.connection.RedisClusterConfiguration;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Redis Cluster 拓扑验证矩阵（C9）：在真实 Redis Cluster 上验证平台 Redis 平面的集群语义。
 *
 * <p>默认不运行（外部中间件不作为测试前置）。开启（需先按 deploy/infra/docker-compose-redis-cluster.yml
 * 起 6 节点并完成 --cluster create）：</p>
 * <pre>
 *   mvn -o -pl yunxi-integration-test test -Dyunxi.redis.cluster.it=true \
 *       -DREDIS_CLUSTER_NODES=127.0.0.1:7000,127.0.0.1:7001,127.0.0.1:7002 \
 *       -DREDIS_PASSWORD=redispass -Dtest=RedisClusterTopologyE2eTest
 * </pre>
 *
 * <p>四类验证：① cluster.nodes 装配后 nativeClient 是 RedisClusterClient；② 带 hash tag 的多 key Lua
 * 脚本在 Cluster 下真实执行成功（非 fail-open）；③ MOVED 重定向由 Lettuce 自动处理；④ db0 约束由
 * RedisClusterTopologyGuardian 启动期拒绝非 0（单测锁定，本类不重复）。</p>
 */
@EnabledIfSystemProperty(named = "yunxi.redis.cluster.it", matches = "true")
class RedisClusterTopologyE2eTest {

    private static final String NODES = System.getProperty(
            "REDIS_CLUSTER_NODES", "127.0.0.1:7000,127.0.0.1:7001,127.0.0.1:7002");
    private static final String PASSWORD = System.getProperty("REDIS_PASSWORD", "redispass");
    private static LettuceConnectionFactory factory;
    private static StringRedisTemplate template;
    private static final String KEY_PREFIX = "yunxi:e2e:cluster:";

    @BeforeAll
    static void setUp() {
        RedisClusterConfiguration config = new RedisClusterConfiguration();
        for (String node : NODES.split(",")) {
            String[] hp = node.trim().split(":");
            config.clusterNode(hp[0], Integer.parseInt(hp[1]));
        }
        config.setPassword(PASSWORD);
        factory = new LettuceConnectionFactory(config);
        factory.afterPropertiesSet();
        template = new StringRedisTemplate(factory);
        template.afterPropertiesSet();
    }

    @AfterAll
    static void tearDown() {
        if (factory != null) {
            factory.destroy();
        }
    }

    @Test
    @DisplayName("cluster.nodes 装配后 nativeClient 为 RedisClusterClient")
    void nativeClientIsRedisClusterClient() {
        assertTrue(factory.getNativeClient() instanceof io.lettuce.core.cluster.RedisClusterClient,
                "配置 cluster.nodes 后应为 RedisClusterClient（C2 已兼容分支）");
    }

    @Test
    @DisplayName("Cluster 下带 hash tag 的多 key Lua 脚本真实执行（非 fail-open）")
    void multiKeyLuaExecutesAcrossCluster() {
        String key = KEY_PREFIX + UUID.randomUUID().toString().substring(0, 8);
        // 4 个 key 共享 hash tag，模拟熔断状态机（C3）。
        List<String> keys = List.of(
                "{" + key + "}:success", "{" + key + "}:failure",
                "{" + key + "}:state", "{" + key + "}:until");
        org.springframework.data.redis.core.script.DefaultRedisScript<Long> script =
                new org.springframework.data.redis.core.script.DefaultRedisScript<>(
                        "redis.call('set', KEYS[1], '1')\n"
                                + "redis.call('set', KEYS[2], '2')\n"
                                + "redis.call('set', KEYS[3], 'OPEN')\n"
                                + "redis.call('set', KEYS[4], '99')\n"
                                + "return 1",
                        Long.class);
        assertEquals(1L, template.execute(script, keys));
        assertEquals("OPEN", template.opsForValue().get(keys.get(2)));
        template.delete(keys);
    }

    @Test
    @DisplayName("MOVED 重定向由 Lettuce 自动处理：跨槽读写通过")
    void movedRedirectHandledByLettuce() {
        List<String> keys = new ArrayList<>();
        try {
            // 生成落在不同 slot 的 key，逐个写入再读回，验证 Lettuce 自动 MOVED/ASK 重定向。
            for (int i = 0; i < 12; i++) {
                String k = KEY_PREFIX + "moved:" + UUID.randomUUID();
                template.opsForValue().set(k, "v" + i);
                keys.add(k);
            }
            for (int i = 0; i < keys.size(); i++) {
                assertEquals("v" + i, template.opsForValue().get(keys.get(i)));
            }
        } finally {
            template.delete(keys);
        }
    }

    @Test
    @DisplayName("无 hash tag 的多 key 删除在 Cluster 下抛 CROSSSLOT（锁定缺陷检测能力）")
    void crossSlotDeleteIsRejectedByCluster() {
        // 证明测试环境确实是 Cluster：两个不同 slot 的 key 一起删除会被 Redis 拒绝。
        String k1 = KEY_PREFIX + "cross:A-" + UUID.randomUUID();
        String k2 = KEY_PREFIX + "cross:B-" + UUID.randomUUID();
        template.opsForValue().set(k1, "1");
        template.opsForValue().set(k2, "2");
        try {
            RuntimeException ex = org.junit.jupiter.api.Assertions.assertThrows(
                    RuntimeException.class, () -> template.delete(List.of(k1, k2)));
            assertTrue(ex.getMessage() != null
                            && ex.getMessage().toUpperCase().contains("CROSSSLOT"),
                    "跨槽删除应被子系统拒绝，实际异常: " + ex.getMessage());
        } finally {
            template.delete(k1);
            template.delete(k2);
        }
    }
}
