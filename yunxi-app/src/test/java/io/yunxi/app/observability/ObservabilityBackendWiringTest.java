package io.yunxi.app.observability;

import io.yunxi.observability.AuditSink;
import io.yunxi.observability.TraceStore;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 可观测后端装配验证：cluster 用 Redis 共享实现，standalone 用内存实现，两模式互斥唯一。
 */
class ObservabilityBackendWiringTest {

    /** cluster 模式：审计/轨迹必须是 Redis 实现。 */
    @Nested
    @SpringBootTest(properties = {
            "yunxi.cluster.mode=cluster",
            "yunxi.file-storage.backend=s3",
            "yunxi.file-storage.bucket=test-bucket",
            "yunxi.file-storage.endpoint=http://localhost:9000",
            "yunxi.file-storage.access-key=test",
            "yunxi.file-storage.secret-key=test",
            "spring.data.redis.host=127.0.0.1",
            "spring.data.redis.port=6379",
            "llm.api-key=dummy",
            "yunxi.security.user-password=test-password",
            "logging.level.root=ERROR"
    })
    class Cluster {
        @Autowired private AuditSink auditSink;
        @Autowired private TraceStore traceStore;

        @Test
        void usesRedisBackends() {
            assertTrue(auditSink instanceof RedisAuditSink, "cluster 审计须为 Redis 实现");
            assertTrue(traceStore instanceof RedisTraceStore, "cluster 轨迹须为 Redis 实现");
        }
    }

    /** standalone 模式（默认）：审计/轨迹必须是内存实现。 */
    @Nested
    @SpringBootTest(properties = {
            "yunxi.cluster.mode=standalone",
            "llm.api-key=dummy",
            "yunxi.security.user-password=test-password",
            "logging.level.root=ERROR"
    })
    class Standalone {
        @Autowired private AuditSink auditSink;
        @Autowired private TraceStore traceStore;

        @Test
        void usesInMemoryBackends() {
            assertTrue(auditSink.getClass().getName().contains("InMemory"), "standalone 审计须为内存实现");
            assertTrue(traceStore.getClass().getName().contains("InMemory"), "standalone 轨迹须为内存实现");
        }
    }
}
