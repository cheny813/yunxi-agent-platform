package io.yunxi.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yunxi.app.resilience.RedisResilienceState;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 在真实 Redis 上验证集群韧性状态的端到端语义：限流计数跨实例累加、熔断状态跨实例共享。
 *
 * <p>模拟集群：两个独立 {@link RedisResilienceState} 实例（nodeA / nodeB）共用同一 Redis，
 * 验证"nodeA 限流超限后 nodeB 立即拒绝"（跨实例累加）与"nodeA 打开熔断后 nodeB 立即看到 OPEN"。
 *
 * <p>默认不运行。开启：{@code -Dyunxi.redis.it=true -Dtest=ClusterResilienceRedisE2eTest}。
 */
@EnabledIfSystemProperty(named = "yunxi.redis.it", matches = "true")
class ClusterResilienceRedisE2eTest {

    private static final String KEY_PREFIX = "yunxi:e2e:resilience:";
    private static final String DEFAULT_REDIS_PASSWORD = "redispass";

    private LettuceConnectionFactory factory;
    private StringRedisTemplate template;
    private RedisResilienceState nodeA;
    private RedisResilienceState nodeB;
    private final String testId = UUID.randomUUID().toString().substring(0, 8);

    @BeforeEach
    void setUp() {
        String host = System.getProperty("REDIS_HOST", "127.0.0.1");
        int port = Integer.parseInt(System.getProperty("REDIS_PORT", "6379"));
        String password = System.getProperty("REDIS_PASSWORD", DEFAULT_REDIS_PASSWORD);
        factory = new LettuceConnectionFactory(lettuceConf(host, port, password));
        factory.afterPropertiesSet();
        template = new StringRedisTemplate(factory);
        template.afterPropertiesSet();
        ping();
        cleanKeys();

        ObjectProvider<StringRedisTemplate> provider = new ObjectProvider<>() {
            @Override public StringRedisTemplate getObject() { return template; }
            @Override public StringRedisTemplate getIfAvailable() { return template; }
            @Override public StringRedisTemplate getIfUnique() { return template; }
            @Override public StringRedisTemplate getObject(Object... args) { return template; }
        };
        nodeA = new RedisResilienceState(provider);
        nodeB = new RedisResilienceState(provider);
    }

    @AfterEach
    void tearDown() {
        cleanKeys();
        factory.destroy();
    }

    @Test
    @DisplayName("限流计数跨实例累加：A 用满配额后 B 立即被拒")
    void rateLimitSharedAcrossInstances() {
        String key = testId + ":model:g1:m1";
        int limit = 3;
        // nodeA 消费 2 次，nodeB 消费 1 次 → 达到 limit。
        assertTrue(nodeA.acquirePermission(key, limit, 60));
        assertTrue(nodeA.acquirePermission(key, limit, 60));
        assertTrue(nodeB.acquirePermission(key, limit, 60));
        // 再来的请求（无论哪个实例）都应被拒。
        assertFalse(nodeA.acquirePermission(key, limit, 60));
        assertFalse(nodeB.acquirePermission(key, limit, 60));
    }

    @Test
    @DisplayName("熔断状态跨实例共享：A 打开后 B 立即看到 OPEN")
    void circuitStateSharedAcrossInstances() {
        String key = testId + ":model:g1:m2";
        assertFalse(nodeA.isCircuitOpen(key));

        // nodeA 连续失败达到阈值（minCalls=3, 100% 失败率）→ 打开熔断。
        for (int i = 0; i < 3; i++) {
            nodeA.recordOutcome(key, false, 50, 3, 60);
        }
        assertTrue(nodeA.isCircuitOpen(key), "A 侧应看到 OPEN");
        assertTrue(nodeB.isCircuitOpen(key), "B 侧应立即看到同一 OPEN（跨实例共享）");
    }

    @Test
    @DisplayName("fail-open：Redis 异常时限流放行、熔断关闭")
    void failOpenWhenRedisUnavailable() {
        ObjectProvider<StringRedisTemplate> missing = new ObjectProvider<>() {
            @Override public StringRedisTemplate getObject() { return null; }
            @Override public StringRedisTemplate getIfAvailable() { return null; }
            @Override public StringRedisTemplate getIfUnique() { return null; }
            @Override public StringRedisTemplate getObject(Object... args) { return null; }
        };
        RedisResilienceState degraded = new RedisResilienceState(missing);
        assertTrue(degraded.acquirePermission("any", 1, 1));
        assertFalse(degraded.isCircuitOpen("any"));
    }

    private static org.springframework.data.redis.connection.RedisStandaloneConfiguration lettuceConf(
            String host, int port, String password) {
        org.springframework.data.redis.connection.RedisStandaloneConfiguration conf =
                new org.springframework.data.redis.connection.RedisStandaloneConfiguration(host, port);
        if (password != null && !password.isBlank()) {
            conf.setPassword(password);
        }
        return conf;
    }

    private void ping() {
        try (RedisConnection conn = factory.getConnection()) {
            conn.ping();
        }
    }

    private void cleanKeys() {
        for (String k : template.keys(KEY_PREFIX + "*")) {
            template.delete(k);
        }
    }
}
