package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import io.yunxi.observability.AuditEvent;
import io.yunxi.observability.AuditSink;
import io.yunxi.runtime.ProtocolUserIdResolver;
import io.yunxi.runtime.tenant.CallIdentity;
import io.yunxi.runtime.tenant.InvocationContext;
import io.yunxi.runtime.tenant.TenantIdentityResolver;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 身份入口强化（fail-closed 与全头覆写）测试：
 * jwt 模式验签失败直接 401 不回退裸头；验签成功后三头全部覆写为验签值；
 * dev fallback 统一读 X-Yunxi-App-Id（废弃旧 X-App-Id）。
 */
class UserIdCaptureFilterIdentityHardeningTest {

    private final ProtocolUserIdResolver legacyResolver = new ProtocolUserIdResolver();
    private MockHttpServletRequest request;
    private MockHttpServletResponse response;

    @BeforeEach
    void setUp() {
        request = new MockHttpServletRequest();
        response = new MockHttpServletResponse();
        InvocationContext.clear();
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static TenantIdentityResolver spiOf(CallIdentity identity) {
        return headers -> Optional.of(identity);
    }

    @Test
    void failClosedMode_unverifiedIdentity_returns401AndSkipsChain() throws Exception {
        TenantIdentityResolver spi = headers -> Optional.empty();
        UserIdCaptureFilter filter = new UserIdCaptureFilter(legacyResolver, spi, true, null);
        SecurityContextHolder.getContext()
                .setAuthentication(new TestingAuthenticationToken("admin", "n/a", "PLATFORM"));
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertEquals(401, response.getStatus(), "jwt 模式验签失败必须 401，不得回退裸头");
        verify(chain, never()).doFilter(any(), any());
    }

    @Test
    void failClosedMode_channelCallbackWithoutAuth_fallsBackToLegacy() throws Exception {
        // IM 渠道回调端点无平台认证上下文（真实性由框架回调验签保证），不受 fail-closed 闸门影响。
        TenantIdentityResolver spi = headers -> Optional.empty();
        UserIdCaptureFilter filter = new UserIdCaptureFilter(legacyResolver, spi, true, null);
        SecurityContextHolder.clearContext();
        request.addHeader("X-Yunxi-User", "header-user");
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(any(), any());
        assertEquals("header-user", request.getAttribute(UserIdCaptureFilter.USER_ID_ATTR));
    }

    @Test
    void failClosedMode_unverifiedIdentity_emitsAuditEvent() throws Exception {
        TenantIdentityResolver spi = headers -> Optional.empty();
        AuditSink auditSink = mock(AuditSink.class);
        UserIdCaptureFilter filter = new UserIdCaptureFilter(legacyResolver, spi, true, auditSink);
        SecurityContextHolder.getContext()
                .setAuthentication(new TestingAuthenticationToken("admin", "n/a", "PLATFORM"));

        filter.doFilter(request, response, mock(FilterChain.class));

        ArgumentCaptor<AuditEvent> captor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(auditSink).emit(captor.capture());
        assertEquals("identity.unverified_rejected", captor.getValue().type());
    }

    @Test
    void devMode_unverifiedIdentity_stillFallsBackToLegacy() throws Exception {
        TenantIdentityResolver spi = headers -> Optional.empty();
        UserIdCaptureFilter filter = new UserIdCaptureFilter(legacyResolver, spi, false, null);
        request.addHeader("X-Yunxi-User", "header-user");
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(any(), any());
        assertEquals("header-user", request.getAttribute(UserIdCaptureFilter.USER_ID_ATTR));
    }

    @Test
    void verifiedIdentity_masksForgedUserAndAppHeaders() throws Exception {
        request.addHeader("X-Yunxi-User", "forged-user");
        request.addHeader("X-Yunxi-App-Id", "forged-app");
        UserIdCaptureFilter filter =
                new UserIdCaptureFilter(legacyResolver, spiOf(new CallIdentity("t1", "verified-user", "verified-app")), false, null);
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        ArgumentCaptor<HttpServletRequest> captor = ArgumentCaptor.forClass(HttpServletRequest.class);
        verify(chain).doFilter(captor.capture(), any());
        HttpServletRequest downstream = captor.getValue();
        assertEquals("verified-user", downstream.getHeader("X-Yunxi-User"), "伪造 user 裸头必须被验签值遮蔽");
        assertEquals("verified-app", downstream.getHeader("X-Yunxi-App-Id"), "伪造 app 裸头必须被验签值遮蔽");
    }

    @Test
    void verifiedIdentity_masksForgedScopeHeaders() throws Exception {
        request.addHeader("X-Yunxi-Org", "org-forged");
        request.addHeader("X-Yunxi-Site", "site-forged");
        UserIdCaptureFilter filter = new UserIdCaptureFilter(legacyResolver,
                spiOf(new CallIdentity("t1", "verified-user", "app", "org-verified", "site-verified")), false, null);
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        ArgumentCaptor<HttpServletRequest> captor = ArgumentCaptor.forClass(HttpServletRequest.class);
        verify(chain).doFilter(captor.capture(), any());
        HttpServletRequest downstream = captor.getValue();
        assertEquals("org-verified", downstream.getHeader("X-Yunxi-Org"), "伪造机构裸头必须被验签 scope 遮蔽");
        assertEquals("site-verified", downstream.getHeader("X-Yunxi-Site"), "伪造站点裸头必须被验签 scope 遮蔽");
    }

    @Test
    void verifiedIdentity_blankAppMasksForgedAppHeader() throws Exception {
        request.addHeader("X-Yunxi-App-Id", "forged-app");
        UserIdCaptureFilter filter =
                new UserIdCaptureFilter(legacyResolver, spiOf(new CallIdentity("t1", "verified-user", "")), false, null);
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        ArgumentCaptor<HttpServletRequest> captor = ArgumentCaptor.forClass(HttpServletRequest.class);
        verify(chain).doFilter(captor.capture(), any());
        assertNull(captor.getValue().getHeader("X-Yunxi-App-Id"),
                "验签无应用身份时不得透传伪造的应用裸头");
    }

    @Test
    void legacyFallback_readsUnifiedAppHeader() throws Exception {
        request.addHeader("X-Yunxi-User", "header-user");
        request.addHeader("X-Tenant-Id", "legacy-tenant");
        request.addHeader("X-Yunxi-App-Id", "app-legacy");
        UserIdCaptureFilter filter = new UserIdCaptureFilter(legacyResolver, null, false, null);
        FilterChain chain = (req, res) -> assertEquals("app-legacy", InvocationContext.current().appId(),
                "dev fallback 必须读统一头名 X-Yunxi-App-Id");

        filter.doFilter(request, response, chain);
    }
}
