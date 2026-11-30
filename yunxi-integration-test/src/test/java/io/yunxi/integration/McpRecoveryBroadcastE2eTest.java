package io.yunxi.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yunxi.fabric.CrossInstanceEvent;
import io.yunxi.fabric.CrossInstanceEventBus;
import io.yunxi.fabric.CrossInstanceEventType;
import io.yunxi.fabric.RedisMessageBus;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import reactor.core.Disposable;

/**
 * 在真实 Redis pub/sub 上验证 MCP 恢复广播的端到端语义：一个节点发布，所有订阅节点都收到。
 *
 * <p>单 JVM 内构造两个独立 {@link CrossInstanceEventBus}（共享同一 Redis）——Redis pub/sub 是广播语义，
 * 等价于两个集群节点；不需要真起两个进程。这验证了"事件驱动广播替代各实例 pending 表"的核心链路。
 *
 * <p>默认不运行。开启：{@code -Dyunxi.redis.it=true -Dtest=McpRecoveryBroadcastE2eTest}。
 */
@EnabledIfSystemProperty(named = "yunxi.redis.it", matches = "true")
class McpRecoveryBroadcastE2eTest {

    private static final String KEY_PREFIX = "yunxi:e2e:mcp-broadcast:";
    private static final String DEFAULT_REDIS_PASSWORD = "redispass";

    private LettuceConnectionFactory factory;
    private StringRedisTemplate template;
    private CrossInstanceEventBus nodeA;
    private CrossInstanceEventBus nodeB;
    private final String testId = UUID.randomUUID().toString().substring(0, 8);

    @BeforeEach
    void setUp() {
        String host = System.getProperty("REDIS_HOST", "127.0.0.1");
        int port = Integer.parseInt(System.getProperty("REDIS_PORT", "6379"));
        String password = System.getProperty("REDIS_PASSWORD", DEFAULT_REDIS_PASSWORD);
        RedisStandaloneConfiguration conf = new RedisStandaloneConfiguration(host, port);
        if (password != null && !password.isBlank()) {
            conf.setPassword(password);
        }
        factory = new LettuceConnectionFactory(conf);
        factory.afterPropertiesSet();
        template = new StringRedisTemplate(factory);
        template.afterPropertiesSet();

        // 两个独立 bus 实例 = 两个集群节点。必须用**相同** keyPrefix 才能落同一 pub/sub 通道
        // （真实集群各实例配同一 yunxi.cluster.key-prefix，本测试复刻这一点）。
        String sharedPrefix = KEY_PREFIX + testId + ":";
        RedisMessageBus busA = new RedisMessageBus(template, sharedPrefix);
        RedisMessageBus busB = new RedisMessageBus(template, sharedPrefix);
        nodeA = new CrossInstanceEventBus(busA);
        nodeB = new CrossInstanceEventBus(busB);
    }

    @AfterEach
    void tearDown() {
        factory.destroy();
    }

    @Test
    @DisplayName("MCP 恢复事件：节点 A 发布，节点 B 收到完整事件（type + agentId payload）")
    void mcpRecoveryEventReachesOtherNode() throws Exception {
        CountDownLatch latch = new CountDownLatch(1);
        CopyOnWriteArrayList<CrossInstanceEvent> received = new CopyOnWriteArrayList<>();
        String agentId = testId + "-agent";

        // 先建立订阅（pub/sub 不保留历史，必须先订阅再发布）。
        Disposable subscription = nodeB.subscribe(CrossInstanceEventType.MCP_RECOVERED, event -> {
            received.add(event);
            latch.countDown();
        });
        try {
            // 等待订阅真正建立（Lettuce subscribe 是异步的）。
            Thread.sleep(300);

            nodeA.publish(CrossInstanceEvent.of(
                    CrossInstanceEventType.MCP_RECOVERED,
                    java.util.Map.of("agentId", agentId),
                    "node-a"));

            assertTrue(latch.await(10, TimeUnit.SECONDS), "节点 B 应在 10s 内收到广播");
            CrossInstanceEvent event = received.get(0);
            assertEquals(CrossInstanceEventType.MCP_RECOVERED, event.getType());
            assertEquals(agentId, event.getPayload().get("agentId"));
            assertEquals("node-a", event.getSourceInstanceKey());
        } finally {
            subscription.dispose();
        }
    }

    @Test
    @DisplayName("广播语义：两个订阅节点都收到同一事件（全集群同步）")
    void broadcastReachesAllSubscribers() throws Exception {
        CountDownLatch latch = new CountDownLatch(2);
        CopyOnWriteArrayList<String> sources = new CopyOnWriteArrayList<>();
        java.util.function.Consumer<CrossInstanceEvent> handler = event -> {
            sources.add(event.getSourceInstanceKey());
            latch.countDown();
        };

        Disposable subB = nodeB.subscribe(CrossInstanceEventType.MCP_RECOVERED, handler);
        // 第三个节点（模拟 3 副本集群）。
        CrossInstanceEventBus nodeC = new CrossInstanceEventBus(
                new RedisMessageBus(template, KEY_PREFIX + testId + ":"));
        Disposable subC = nodeC.subscribe(CrossInstanceEventType.MCP_RECOVERED, handler);
        try {
            Thread.sleep(300);
            nodeA.publish(CrossInstanceEvent.of(
                    CrossInstanceEventType.MCP_RECOVERED,
                    java.util.Map.of("agentId", testId + "-shared"),
                    "node-a"));

            assertTrue(latch.await(10, TimeUnit.SECONDS), "两个订阅节点都应收到事件");
            assertEquals(2, sources.size());
            assertTrue(sources.stream().allMatch("node-a"::equals));
        } finally {
            subB.dispose();
            subC.dispose();
        }
    }
}
