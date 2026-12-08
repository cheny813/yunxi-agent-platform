package io.yunxi.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.yunxi.app.observability.RedisAuditSink;
import io.yunxi.app.observability.RedisTraceStore;
import io.yunxi.observability.AuditEvent;
import io.yunxi.observability.TraceRecord;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 在真实 Redis 上验证审计/轨迹的集群共享语义：实例 A 写入，实例 B 立即读到。
 *
 * <p>默认不运行。开启：{@code -Dyunxi.redis.it=true -Dtest=ClusterObservabilityRedisE2eTest}。
 */
@EnabledIfSystemProperty(named = "yunxi.redis.it", matches = "true")
class ClusterObservabilityRedisE2eTest {

    private static final String KEY_PREFIX = "yunxi:e2e:observability:";
    private static final String DEFAULT_REDIS_PASSWORD = "redispass";

    private LettuceConnectionFactory factory;
    private StringRedisTemplate template;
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
        cleanKeys();
    }

    @AfterEach
    void tearDown() {
        cleanKeys();
        factory.destroy();
    }

    @Test
    @DisplayName("轨迹跨实例可见：A 写入 trace，B 读取 + recentTraceIds 可见")
    void traceSharedAcrossInstances() {
        ObjectProvider<StringRedisTemplate> provider = provider();
        RedisTraceStore storeA = new RedisTraceStore(new ObjectMapper(), provider);
        RedisTraceStore storeB = new RedisTraceStore(new ObjectMapper(), provider);
        String traceId = testId + "-trace-1";
        TraceRecord record = new TraceRecord(traceId, "u1", "", "s1", Instant.now(),
                List.of(Map.of("span", "invoke_agent")));

        storeA.record(record);

        TraceRecord read = storeB.read(traceId);
        assertNotNull(read, "实例 B 应能读到 A 写入的轨迹");
        assertEquals(traceId, read.traceId());
        assertEquals(1, read.spans().size());
        assertTrue(storeB.recentTraceIds(100).contains(traceId));
    }

    @Test
    @DisplayName("审计跨实例可见：A emit 的事件 B 侧可从 Redis List 读到")
    void auditSharedAcrossInstances() {
        ObjectProvider<StringRedisTemplate> provider = provider();
        RedisAuditSink sink = new RedisAuditSink(new ObjectMapper(), provider);
        String suffix = testId + "-audit";
        AuditEvent event = new AuditEvent("test.event", "u1", Instant.now(), Map.of("tag", suffix));

        sink.emit(event);

        List<String> events = template.opsForList().range("yunxi:audit:events", 0, -1);
        assertNotNull(events);
        assertTrue(events.stream().anyMatch(json -> json.contains(suffix)),
                "审计事件应出现在共享 Redis List 中（集群任意实例可见）");
    }

    private ObjectProvider<StringRedisTemplate> provider() {
        return new ObjectProvider<>() {
            @Override public StringRedisTemplate getObject() { return template; }
            @Override public StringRedisTemplate getIfAvailable() { return template; }
            @Override public StringRedisTemplate getIfUnique() { return template; }
            @Override public StringRedisTemplate getObject(Object... args) { return template; }
        };
    }

    private void cleanKeys() {
        for (String k : template.keys("yunxi:trace:*")) {
            template.delete(k);
        }
        template.delete("yunxi:audit:events");
    }
}
