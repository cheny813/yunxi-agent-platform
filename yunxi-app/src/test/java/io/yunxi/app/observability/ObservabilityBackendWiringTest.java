package io.yunxi.app.observability;

import io.yunxi.observability.AuditSink;
import io.yunxi.observability.TraceStore;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 可观测后端装配验证：轨迹两模式统一 JDBC 落库（数据库是集群共享真相源，不按模式切换），
 * 审计 cluster 用 Redis 共享实现、standalone 用内存实现。
 */
class ObservabilityBackendWiringTest {

    /** cluster 模式：审计必须是 Redis 实现；轨迹必须是 JDBC 实现。 */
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
            "yunxi.security.reset-admin-credential=true",
            "logging.level.root=ERROR"
    })
    class Cluster {
        @Autowired private AuditSink auditSink;
        @Autowired private TraceStore traceStore;

        @Test
        void usesRedisAuditAndJdbcTraceBackends() {
            // 审计 sink 由 TenantEnrichingAuditSink 统一包装注入租户维度，真实后端在 delegate。
            assertTrue(auditSink instanceof TenantEnrichingAuditSink
                            && ((TenantEnrichingAuditSink) auditSink).delegate() instanceof RedisAuditSink,
                    "cluster 审计后端须为 Redis 实现");
            // 轨迹 store 由 TenantEnrichingTraceStore 统一包装注入租户维度，真实后端在 delegate。
            assertTrue(traceStore instanceof TenantEnrichingTraceStore
                            && ((TenantEnrichingTraceStore) traceStore).delegate() instanceof JdbcTraceStore,
                    "轨迹后端须为 JDBC 落库实现（集群共享真相源，不按模式切换）");
        }
    }

    /** standalone 模式（默认）：审计必须是内存实现；轨迹与 cluster 同为 JDBC 实现。 */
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
        void usesInMemoryAuditAndJdbcTraceBackends() {
            assertTrue(auditSink instanceof TenantEnrichingAuditSink
                            && ((TenantEnrichingAuditSink) auditSink).delegate().getClass().getName().contains("InMemory"),
                    "standalone 审计后端须为内存实现");
            assertTrue(traceStore instanceof TenantEnrichingTraceStore
                            && ((TenantEnrichingTraceStore) traceStore).delegate() instanceof JdbcTraceStore,
                    "轨迹后端须为 JDBC 落库实现（standalone 也写库，与 ConfigCenter 同拓扑）");
        }
    }
}
