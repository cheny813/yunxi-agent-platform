package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import io.yunxi.observability.AuditEvent;
import io.yunxi.observability.AuditSink;
import io.yunxi.runtime.tenant.CallIdentity;
import jakarta.servlet.FilterChain;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.Set;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 第三方应用凭证接入 Filter 契约：三头自报凭证、Bearer 优先、应用→租户归属取自注册表且要求 ACTIVE、
 * 机器对机器身份以 appId 作用户占位，未注册或非 ACTIVE 一律拒绝；注册表中开启断言能力的应用，
 * 其终端用户断言经 HMAC 验签后替换 userId，任一校验失败一律 401 且不降级为 appId 身份。
 */
class ApplicationCredentialAuthFilterTest {

    /** 断言测试用明文密钥：与凭证三头里的 secret 一致。 */
    private static final String SECRET = "secret";

    private ConfigCenter configCenter;
    private ApplicationCredentialAuthenticator authenticator;
    private AuditSink auditSink;
    private ApplicationCredentialAuthFilter filter;

    @BeforeEach
    void setUp() {
        configCenter = mock(ConfigCenter.class);
        authenticator = mock(ApplicationCredentialAuthenticator.class);
        auditSink = mock(AuditSink.class);
        filter = new ApplicationCredentialAuthFilter(authenticator, configCenter, auditSink,
                new EndUserAssertionVerifier(300));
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

    @Test
    void validAssertion_setsAssertedUserIdAndAuditsAcceptance() throws Exception {
        stubValidCredential();
        MockHttpServletRequest request = credentialRequestWithAssertion(null,
                signedAssertion("app-a", "u-42", Instant.now().getEpochSecond() + 60, SECRET));
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(any(), any());
        CallIdentity identity =
                (CallIdentity) request.getAttribute(BearerIdentityAuthenticationFilter.VERIFIED_IDENTITY_ATTR);
        assertNotNull(identity);
        assertEquals("tenant-1", identity.tenantId());
        assertEquals("u-42", identity.userId());
        assertEquals("app-a", identity.appId());
        ArgumentCaptor<AuditEvent> audit = ArgumentCaptor.forClass(AuditEvent.class);
        verify(auditSink).emit(audit.capture());
        assertEquals("credential.end_user_assertion_accepted", audit.getValue().type());
    }

    @Test
    void appWithoutAssertionCapability_rejectsAssertionWithoutFallingBackToAppId() throws Exception {
        stubValidCredential(false);
        MockHttpServletRequest request = credentialRequestWithAssertion(null,
                signedAssertion("app-a", "u-42", Instant.now().getEpochSecond() + 60, SECRET));
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertEquals(401, response.getStatus());
        assertEquals("forbidden", response.getErrorMessage());
        verify(chain, never()).doFilter(any(), any());
        assertNull(request.getAttribute(BearerIdentityAuthenticationFilter.VERIFIED_IDENTITY_ATTR));
        assertRejectedAudit("forbidden");
    }

    @Test
    void badSignature_rejectsAssertion() throws Exception {
        stubValidCredential();
        MockHttpServletRequest request = credentialRequestWithAssertion(null,
                signedAssertion("app-a", "u-42", Instant.now().getEpochSecond() + 60, "wrong-secret"));
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertEquals(401, response.getStatus());
        assertEquals("end_user_assertion_invalid", response.getErrorMessage());
        verify(chain, never()).doFilter(any(), any());
        assertNull(request.getAttribute(BearerIdentityAuthenticationFilter.VERIFIED_IDENTITY_ATTR));
        assertRejectedAudit("end_user_assertion_invalid");
    }

    @Test
    void expiredAssertion_rejectsAssertion() throws Exception {
        stubValidCredential();
        MockHttpServletRequest request = credentialRequestWithAssertion(null,
                signedAssertion("app-a", "u-42", Instant.now().getEpochSecond() - 10, SECRET));
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertEquals(401, response.getStatus());
        assertEquals("expired", response.getErrorMessage());
        verify(chain, never()).doFilter(any(), any());
        assertNull(request.getAttribute(BearerIdentityAuthenticationFilter.VERIFIED_IDENTITY_ATTR));
        assertRejectedAudit("expired");
    }

    @Test
    void appIdMismatch_rejectsAssertion() throws Exception {
        stubValidCredential();
        MockHttpServletRequest request = credentialRequestWithAssertion(null,
                signedAssertion("app-b", "u-42", Instant.now().getEpochSecond() + 60, SECRET));
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertEquals(401, response.getStatus());
        assertEquals("app_mismatch", response.getErrorMessage());
        verify(chain, never()).doFilter(any(), any());
        assertNull(request.getAttribute(BearerIdentityAuthenticationFilter.VERIFIED_IDENTITY_ATTR));
        assertRejectedAudit("app_mismatch");
    }

    @Test
    void bearerPresent_ignoresAssertion() throws Exception {
        MockHttpServletRequest request = credentialRequestWithAssertion("Bearer some.jwt.token", "malformed-assertion");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(any(), any());
        assertEquals(200, response.getStatus());
        assertNull(request.getAttribute(BearerIdentityAuthenticationFilter.VERIFIED_IDENTITY_ATTR));
        verify(authenticator, never()).authenticate(any(), any(), any());
        verify(auditSink, never()).emit(any());
    }

    @Test
    void assertionAuthorizationSourceIsRegisteredApplicationOnly() throws Exception {
        String source = Files.readString(
                Path.of("src/main/java/io/yunxi/app/ApplicationCredentialAuthFilter.java"), StandardCharsets.UTF_8);

        assertFalse(source.contains("YUNXI_END_USER_ASSERTION_ALLOWED_APPS"),
                "断言授权不得保留旧环境变量白名单");
        assertFalse(source.contains("System.getenv"),
                "断言授权不得读取进程环境变量");
        assertTrue(source.contains("application.endUserAssertionEnabled()"),
                "断言授权必须直读应用注册记录");
    }

    /** 为断言用例装配合法凭证三头与 ACTIVE 应用注册表。 */
    private void stubValidCredential() {
        stubValidCredential(true);
    }

    /** 装配合法凭证三头，并按用例需要设置注册记录上的终端用户断言能力。 */
    private void stubValidCredential(boolean assertionEnabled) {
        when(authenticator.authenticate("app-a", "key-1", SECRET)).thenReturn(true);
        when(configCenter.getApplicationDirect("app-a")).thenAnswer(inv -> configCenter.getApplication("app-a"));
        when(configCenter.getApplication("app-a")).thenReturn(Optional.of(
                RegisteredApplication.active("app-a", "tenant-1").withEndUserAssertion(assertionEnabled)));
    }

    /** 断言拒绝时必须有审计事件，reason 与响应原因一致。 */
    private void assertRejectedAudit(String reason) {
        ArgumentCaptor<AuditEvent> audit = ArgumentCaptor.forClass(AuditEvent.class);
        verify(auditSink).emit(audit.capture());
        assertEquals("credential.end_user_assertion_rejected", audit.getValue().type());
        assertEquals(reason, audit.getValue().payload().get("reason"));
    }

    /** 用给定密钥签发一条格式规范的终端用户断言。 */
    private static String signedAssertion(String appId, String userId, long exp, String secret) {
        String canonical = "appId=" + appId + "&userId=" + userId + "&exp=" + exp;
        return canonical + "&sig=" + hmac(canonical, secret);
    }

    /** 计算断言签名（规范串 = 去掉 sig 后的原样前缀）。 */
    private static String hmac(String canonical, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 不可用", e);
        }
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

    private static MockHttpServletRequest credentialRequestWithAssertion(String authorization, String assertion) {
        MockHttpServletRequest request = credentialRequest(authorization);
        request.addHeader("X-Yunxi-End-User", assertion);
        return request;
    }
}
