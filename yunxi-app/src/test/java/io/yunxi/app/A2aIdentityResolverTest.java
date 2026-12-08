package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.yunxi.definition.TenantStatus;
import io.yunxi.runtime.tenant.InvocationContext;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A2A 身份快照验证：服务端完整性身份经 header 传递并原样还原，不依赖逐头解析；
 * 客户端伪造头因服务端强制覆盖而无法注入身份。
 */
class A2aIdentityResolverTest {

    private final A2aIdentityResolver resolver = new A2aIdentityResolver();

    @Test
    void roundTripsFullIdentitySnapshot() {
        InvocationContext original = new InvocationContext(
                "t1", TenantStatus.ACTIVE, "u-1", "app-1", "trace-1", Map.of("scope", "read"));

        InvocationContext restored = resolver.resolve(
                Map.of(A2aIdentityResolver.IDENTITY_HEADER, A2aIdentityResolver.serialize(original)));

        assertEquals(original, restored, "完整身份须原样还原（含 status/user/app/trace/claims）");
    }

    @Test
    void nullWhenNoServerSnapshot() {
        assertNull(resolver.resolve(Map.of()), "无服务端快照时返回 null，内核按 fail-open 透传");
    }

    @Test
    void malformedSnapshotFailsClosed() {
        assertThrows(IllegalStateException.class,
                () -> resolver.resolve(Map.of(A2aIdentityResolver.IDENTITY_HEADER, "not-json")));
    }
}
