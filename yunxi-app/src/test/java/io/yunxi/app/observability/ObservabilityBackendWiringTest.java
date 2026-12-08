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
            // 集群形态守卫拒绝 dev 身份（启动期 fail-closed），测试用 jwt 形态占位配置。
            "yunxi.identity.mode=jwt",
            "yunxi.identity.jwt-issuer=https://test.local",
            "yunxi.identity.jwt-audience=test-audience",
            "yunxi.identity.jwt-jwks-url=http://localhost:1/jwks.json",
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
            // 审计 sink 由 TenantEnrichingAuditSink 统一包装注入租户维度，真实后端在 delegate。
            assertTrue(auditSink instanceof TenantEnrichingAuditSink
                            && ((TenantEnrichingAuditSink) auditSink).delegate() instanceof RedisAuditSink,
                    "cluster 审计后端须为 Redis 实现");
            // 轨迹 store 由 TenantEnrichingTraceStore 统一包装注入租户维度，真实后端在 delegate。
            assertTrue(traceStore instanceof TenantEnrichingTraceStore
                            && ((TenantEnrichingTraceStore) traceStore).delegate() instanceof RedisTraceStore,
                    "cluster 轨迹后端须为 Redis 实现");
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
            assertTrue(auditSink instanceof TenantEnrichingAuditSink
                            && ((TenantEnrichingAuditSink) auditSink).delegate().getClass().getName().contains("InMemory"),
                    "standalone 审计后端须为内存实现");
            assertTrue(traceStore instanceof TenantEnrichingTraceStore
                            && ((TenantEnrichingTraceStore) traceStore).delegate().getClass().getName().contains("InMemory"),
                    "standalone 轨迹后端须为内存实现");
        }
    }
}
