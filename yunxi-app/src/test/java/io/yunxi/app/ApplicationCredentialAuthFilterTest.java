package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.ApplicationCredential;
import io.yunxi.definition.ApplicationStatus;
import io.yunxi.definition.RegisteredApplication;
import io.yunxi.observability.AuditSink;
import io.yunxi.runtime.tenant.CallIdentity;
import jakarta.servlet.FilterChain;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 第三方应用凭证接入 Filter 契约：三头自报凭证、Bearer 优先、应用→租户归属取自注册表且要求 ACTIVE、
 * 机器对机器身份以 appId 作用户占位，未注册或非 ACTIVE 一律拒绝。
 */
class ApplicationCredentialAuthFilterTest {

    private ConfigCenter configCenter;
    private ApplicationCredentialAuthenticator authenticator;
    private AuditSink auditSink;
    private ApplicationCredentialAuthFilter filter;

    @BeforeEach
    void setUp() {
        configCenter = mock(ConfigCenter.class);
        authenticator = mock(ApplicationCredentialAuthenticator.class);
        auditSink = mock(AuditSink.class);
        filter = new ApplicationCredentialAuthFilter(authenticator, configCenter, auditSink);
        SecurityContextHolder.clearContext();
    }

    @Test
    void validCredential_activeApp_authenticatesWithSpunIdentity() throws Exception {
        when(authenticator.authenticate("app-a", "key-1", "secret")).thenReturn(true);
        when(configCenter.getApplicationDirect("app-a")).thenAnswer(inv -> configCenter.getApplication("app-a"));
        when(configCenter.getApplication("app-a"))
                .thenReturn(Optional.of(RegisteredApplication.active("app-a", "tenant-1")));

        MockHttpServletRequest request = credentialRequest(null);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(any(), any());
        assertNotNull(SecurityContextHolder.getContext().getAuthentication());
        assertNotNull(request.getAttribute(BearerIdentityAuthenticationFilter.VERIFIED_IDENTITY_ATTR));
        CallIdentity identity =
                (CallIdentity) request.getAttribute(BearerIdentityAuthenticationFilter.VERIFIED_IDENTITY_ATTR);
        assertEquals("tenant-1", identity.tenantId(), "tenantId 来自注册表，不信入站裸头");
        assertEquals("app-a", identity.appId());
        assertEquals("app-a", identity.userId(), "机器对机器身份用 appId 作用户占位");
    }

    @Test
    void bearerPresent_skipsCredentialAuth() throws Exception {
        when(authenticator.authenticate(any(), any(), any())).thenReturn(true);

        MockHttpServletRequest request = credentialRequest("Bearer some.jwt.token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(authenticator, never()).authenticate(any(), any(), any());
        verify(chain).doFilter(any(), any());
    }

    @Test
    void invalidCredential_rejects401() throws Exception {
        when(authenticator.authenticate("app-a", "key-1", "secret")).thenReturn(false);

        MockHttpServletRequest request = credentialRequest(null);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertEquals(401, response.getStatus());
        verify(chain, never()).doFilter(any(), any());
    }

    @Test
    void unregisteredApp_rejects401EvenWithValidCredential() throws Exception {
        when(authenticator.authenticate("app-x", "key-1", "secret")).thenReturn(true);
        when(configCenter.getApplicationDirect("app-x")).thenReturn(Optional.empty());
        when(configCenter.getApplication("app-x")).thenReturn(Optional.empty());

        MockHttpServletRequest request = credentialRequest(null, "app-x");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertEquals(401, response.getStatus());
        verify(chain, never()).doFilter(any(), any());
    }

    @Test
    void suspendedApp_rejects401() throws Exception {
        when(authenticator.authenticate("app-a", "key-1", "secret")).thenReturn(true);
        RegisteredApplication suspended = RegisteredApplication.active("app-a", "tenant-1")
                .withStatus(ApplicationStatus.SUSPENDED);
        when(configCenter.getApplicationDirect("app-a")).thenAnswer(inv -> configCenter.getApplication("app-a"));
        when(configCenter.getApplication("app-a")).thenReturn(Optional.of(suspended));

        MockHttpServletRequest request = credentialRequest(null);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertEquals(401, response.getStatus());
        verify(chain, never()).doFilter(any(), any());
    }

    @Test
    void missingHeaders_passThroughWithoutAuth() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(any(), any());
        assertNull(request.getAttribute(BearerIdentityAuthenticationFilter.VERIFIED_IDENTITY_ATTR));
        verify(authenticator, never()).authenticate(any(), any(), any());
    }

    private static MockHttpServletRequest credentialRequest(String authorization) {
        return credentialRequest(authorization, "app-a");
    }

    private static MockHttpServletRequest credentialRequest(String authorization, String appId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Yunxi-App-Id", appId);
        request.addHeader("X-Yunxi-Key-Id", "key-1");
        request.addHeader("X-Yunxi-Secret", "secret");
        if (authorization != null) {
            request.addHeader("Authorization", authorization);
        }
        request.addHeader("X-Tenant-Id", "spoofed-tenant");
        request.addHeader("X-Yunxi-User", "spoofed-user");
        return request;
    }
}
