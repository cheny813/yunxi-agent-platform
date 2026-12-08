package io.yunxi.app.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.yunxi.observability.InMemoryTraceStore;
import io.yunxi.observability.TraceRecord;
import io.yunxi.runtime.tenant.InvocationContext;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** 轨迹租户出口注入：业务写入点不填 tenantId，由装饰器从统一身份上下文补齐；空租户归一为默认租户。 */
class TenantEnrichingTraceStoreTest {

    private static final String DEFAULT_TENANT = "default";

    @AfterEach
    void clear() {
        InvocationContext.clear();
    }

    private static TraceRecord unbound(String traceId) {
        return new TraceRecord(traceId, "alice", "", "s1", Instant.parse("2026-01-01T00:00:00Z"),
                List.of(Map.of("kind", "test")));
    }

    private static TenantEnrichingTraceStore store(InMemoryTraceStore delegate) {
        return new TenantEnrichingTraceStore(delegate, DEFAULT_TENANT);
    }

    @Test
    void injectsTenantFromIdentity() throws InterruptedException {
        InMemoryTraceStore delegate = new InMemoryTraceStore();
        TenantEnrichingTraceStore store = store(delegate);
        InvocationContext identity = new InvocationContext(
                "tenant-a", io.yunxi.definition.TenantStatus.ACTIVE, "alice", null, null, Map.of());
        InvocationContext.attach(identity);
        try {
            store.record(unbound("t1"));
        } finally {
            InvocationContext.clear();
        }
        assertEquals("tenant-a", delegate.read("t1").tenantId());
    }

    @Test
    void normalizesUnboundIdentityToDefaultTenant() {
        InMemoryTraceStore delegate = new InMemoryTraceStore();
        store(delegate).record(unbound("t1"));
        // 管理面查询强制 tenantId 必填：空租户轨迹是查询不可达的死数据，须归一为默认租户。
        assertEquals(DEFAULT_TENANT, delegate.read("t1").tenantId());
    }

    @Test
    void normalizesIdentityWithoutTenantToDefaultTenant() {
        // 多租户轴关闭的单租户形态：身份已绑定但 tenantId 为 null，同样归属默认租户。
        InMemoryTraceStore delegate = new InMemoryTraceStore();
        TenantEnrichingTraceStore store = store(delegate);
        InvocationContext identity = new InvocationContext(
                null, io.yunxi.definition.TenantStatus.ACTIVE, "alice", null, null, Map.of());
        InvocationContext.attach(identity);
        try {
            store.record(unbound("t1"));
        } finally {
            InvocationContext.clear();
        }
        assertEquals(DEFAULT_TENANT, delegate.read("t1").tenantId());
    }

    @Test
    void preservesExplicitTenant() {
        InMemoryTraceStore delegate = new InMemoryTraceStore();
        TenantEnrichingTraceStore store = store(delegate);
        InvocationContext identity = new InvocationContext(
                "tenant-a", io.yunxi.definition.TenantStatus.ACTIVE, "alice", null, null, Map.of());
        InvocationContext.attach(identity);
        try {
            store.record(new TraceRecord("t1", "alice", "tenant-b", "s1",
                    Instant.parse("2026-01-01T00:00:00Z"), List.of()));
        } finally {
            InvocationContext.clear();
        }
        assertEquals("tenant-b", delegate.read("t1").tenantId());
    }

    @Test
    void delegatesReadAndQueryUnchanged() {
        InMemoryTraceStore delegate = new InMemoryTraceStore();
        TenantEnrichingTraceStore store = store(delegate);
        delegate.record(new TraceRecord("t1", "alice", "tenant-a", "s1",
                Instant.parse("2026-01-01T00:00:00Z"), List.of()));
        assertEquals("t1", store.read("t1").traceId());
        assertNull(store.read("missing"));
        assertEquals(1, store.query(new io.yunxi.observability.TraceQuery(
                "tenant-a", null, null, null, null, 0, 10)).size());
    }
}
