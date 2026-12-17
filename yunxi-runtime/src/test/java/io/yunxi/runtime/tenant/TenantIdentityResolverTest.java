package io.yunxi.runtime.tenant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * {@link TenantIdentityResolver} 契约 + 本地开发实现 {@link HeaderIdentityResolver} 测试。
 *
 * <p>验证从入站头解析 {@link CallIdentity}（tenantId/userId/appId），缺失身份头返回 empty
 * （由上层决定 401/403），生产实现 {@link JwtIdentityResolver} 可经 SPI 无缝替换。</p>
 */
class TenantIdentityResolverTest {

    private final TenantIdentityResolver resolver = new HeaderIdentityResolver();

    @Test
    void resolvesAllIdentityHeaders() {
        Optional<CallIdentity> identity = resolver.resolve(Map.of(
                HeaderIdentityResolver.HEADER_TENANT_ID, "t1",
                HeaderIdentityResolver.HEADER_USER_ID, "u-42",
                HeaderIdentityResolver.HEADER_APP_ID, "nutrition-platform"));

        assertTrue(identity.isPresent());
        assertEquals("t1", identity.orElseThrow().tenantId());
        assertEquals("u-42", identity.orElseThrow().userId());
        assertEquals("nutrition-platform", identity.orElseThrow().appId());
    }

    @Test
    void resolvesScopeHeaders_inDevMode() {
        Optional<CallIdentity> identity = resolver.resolve(Map.of(
                HeaderIdentityResolver.HEADER_TENANT_ID, "t1",
                HeaderIdentityResolver.HEADER_USER_ID, "u-42",
                HeaderIdentityResolver.HEADER_ORG_ID, "org-1",
                HeaderIdentityResolver.HEADER_SITE_ID, "site-2"));

        assertTrue(identity.isPresent());
        assertEquals("org-1", identity.orElseThrow().orgId());
        assertEquals("site-2", identity.orElseThrow().siteId());
    }

    @Test
    void missingScopeHeaders_defaultEmpty() {
        Optional<CallIdentity> identity = resolver.resolve(Map.of(
                HeaderIdentityResolver.HEADER_TENANT_ID, "t1",
                HeaderIdentityResolver.HEADER_USER_ID, "u-42"));

        assertTrue(identity.isPresent());
        assertEquals("", identity.orElseThrow().orgId());
        assertEquals("", identity.orElseThrow().siteId());
    }

    @Test
    void missingTenantHeader_returnsEmpty() {
        Optional<CallIdentity> identity = resolver.resolve(Map.of(
                HeaderIdentityResolver.HEADER_USER_ID, "u-42"));

        assertTrue(identity.isEmpty(), "缺租户身份不猜，返回 empty 由上层决定拒绝");
    }

    @Test
    void nullHeaders_returnsEmpty() {
        assertTrue(resolver.resolve(null).isEmpty());
    }

    @Test
    void appIdIsOptional_inDevMode() {
        Optional<CallIdentity> identity = resolver.resolve(Map.of(
                HeaderIdentityResolver.HEADER_TENANT_ID, "t1",
                HeaderIdentityResolver.HEADER_USER_ID, "u-42"));

        assertTrue(identity.isPresent());
        assertEquals("", identity.orElseThrow().appId(), "dev 模式无 appId 时为空串占位，不猜");
    }

    @Test
    void headerNames_areCaseInsensitive() {
        Optional<CallIdentity> identity = resolver.resolve(Map.of(
                "x-tenant-id", "t1", "X-YUNXI-USER", "u-42"));

        assertTrue(identity.isPresent());
        assertEquals("t1", identity.orElseThrow().tenantId());
    }
}
