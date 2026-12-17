package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import io.yunxi.definition.TenantStatus;
import io.yunxi.runtime.ProtocolUserIdResolver;
import io.yunxi.runtime.tenant.CallIdentity;
import io.yunxi.runtime.tenant.InvocationContext;
import io.yunxi.runtime.tenant.TenantContext;
import io.yunxi.runtime.tenant.TenantIdentityResolver;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * UserIdCaptureFilter 身份 SPI 接线测试：验签后的 CallIdentity 落到请求属性，供异步协议线程安全回读；
 * SPI 解析失败时回退现有 ProtocolUserIdResolver（dev 零行为变化）。
 */
class UserIdCaptureFilterIdentityTest {

    private ProtocolUserIdResolver legacyResolver;
    private MockHttpServletRequest request;
    private MockHttpServletResponse response;

    @BeforeEach
    void setUp() {
        legacyResolver = new ProtocolUserIdResolver();
        request = new MockHttpServletRequest();
        response = new MockHttpServletResponse();
        InvocationContext.clear();
    }

    @Test
    void identityFromSpi_isStoredInRequestAttributes() throws Exception {
        TenantIdentityResolver spi = headers -> Optional.of(new CallIdentity("t1", "spi-user", "app-1"));
        UserIdCaptureFilter filter = new UserIdCaptureFilter(legacyResolver, spi, false, null);

        filter.doFilter(request, response, mock(FilterChain.class));

        assertEquals("spi-user", request.getAttribute(UserIdCaptureFilter.USER_ID_ATTR));
        assertEquals("t1", request.getAttribute(UserIdCaptureFilter.TENANT_ID_ATTR));
        assertEquals("app-1", request.getAttribute(UserIdCaptureFilter.APP_ID_ATTR));
    }

    @Test
    void verifiedTenant_overridesForgedHeaderInDownstreamRequest() throws Exception {
        // 攻击者持有合法 JWT(tenant=A)，但伪造裸头 X-Tenant-Id=B
        request.addHeader("X-Tenant-Id", "tenant-B-forged");
        TenantIdentityResolver spi = headers -> Optional.of(new CallIdentity("tenant-A-verified", "u-42", "app-1"));
        UserIdCaptureFilter filter = new UserIdCaptureFilter(legacyResolver, spi, false, null);
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        ArgumentCaptor<ServletRequest> captor = ArgumentCaptor.forClass(ServletRequest.class);
        verify(chain).doFilter(captor.capture(), org.mockito.ArgumentMatchers.eq(response));
        HttpServletRequest downstream = (HttpServletRequest) captor.getValue();
        assertEquals("tenant-A-verified", downstream.getHeader("X-Tenant-Id"),
                "验签后的 tenant 必须覆盖伪造裸头，否则下游 TenantResolver 仍读到假的租户");
        assertEquals("tenant-A-verified", downstream.getHeaders("x-tenant-id").nextElement(),
                "Spring MVC @RequestHeader Map 经 getHeaders() 绑定，也必须返回验签后的租户");
    }

    @Test
    void verifiedIdentity_isBoundToInvocationContextDuringChain() throws Exception {
        request.addHeader("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
        TenantIdentityResolver spi = headers -> Optional.of(new CallIdentity("tenant-z", "user-z", "app-z"));
        UserIdCaptureFilter filter = new UserIdCaptureFilter(legacyResolver, spi, false, null);
        FilterChain chain = (req, res) -> {
            InvocationContext ctx = InvocationContext.current();
            assertEquals("tenant-z", ctx.tenantId());
            assertEquals("user-z", ctx.userId());
            assertEquals("app-z", ctx.appId());
            assertEquals("4bf92f3577b34da6a3ce929d0e0e4736", ctx.traceId());
            assertEquals("tenant-z", TenantContext.current());
        };

        filter.doFilter(request, response, chain);

        assertNull(InvocationContext.current(), "请求结束后 ThreadLocal 须清理，防止线程池复用串身份");
    }

    @Test
    void verifiedScope_isBoundToInvocationContext() throws Exception {
        TenantIdentityResolver spi = headers -> Optional.of(
                new CallIdentity("t1", "u-1", "app-1", "org-9", "site-3"));
        UserIdCaptureFilter filter = new UserIdCaptureFilter(legacyResolver, spi, false, null);
        FilterChain chain = (req, res) -> {
            InvocationContext ctx = InvocationContext.current();
            assertEquals("org-9", ctx.orgId());
            assertEquals("site-3", ctx.siteId());
        };

        filter.doFilter(request, response, chain);
    }

    @Test
    void legacyFallback_bindsTenantOnlyInvocationContext() throws Exception {
        request.addHeader("X-Yunxi-User", "header-user");
        request.addHeader("X-Tenant-Id", "legacy-tenant");
        UserIdCaptureFilter filter = new UserIdCaptureFilter(legacyResolver, null, false, null);
        FilterChain chain = (req, res) -> {
            InvocationContext ctx = InvocationContext.current();
            assertEquals("legacy-tenant", ctx.tenantId());
            assertEquals("header-user", ctx.userId());
            assertEquals(TenantStatus.ACTIVE, ctx.tenantStatus());
        };

        filter.doFilter(request, response, chain);
    }

    @Test
    void spiReturnsEmpty_fallsBackToLegacyResolver() throws Exception {
        TenantIdentityResolver spi = headers -> Optional.empty();
        UserIdCaptureFilter filter = new UserIdCaptureFilter(legacyResolver, spi, false, null);
        request.addHeader("X-Yunxi-User", "header-user");

        filter.doFilter(request, response, mock(FilterChain.class));

        assertEquals("header-user", request.getAttribute(UserIdCaptureFilter.USER_ID_ATTR));
        assertNull(request.getAttribute(UserIdCaptureFilter.TENANT_ID_ATTR));
    }

    @Test
    void nullSpi_usesLegacyOnly() throws Exception {
        UserIdCaptureFilter filter = new UserIdCaptureFilter(legacyResolver, null, false, null);
        request.addHeader("X-Yunxi-User", "header-user");

        filter.doFilter(request, response, mock(FilterChain.class));

        assertEquals("header-user", request.getAttribute(UserIdCaptureFilter.USER_ID_ATTR));
    }
}
