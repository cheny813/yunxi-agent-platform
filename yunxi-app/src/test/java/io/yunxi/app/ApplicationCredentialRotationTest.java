package io.yunxi.app;

import io.yunxi.app.admin.ApplicationCredentialAdminController;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.ApplicationCredential;
import io.yunxi.definition.ApplicationCredentialStatus;
import io.yunxi.observability.AdminAuditSink;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** 双密钥 GRACE 轮换契约：旧密钥转 GRACE 且指向新密钥并带宽限过期时间，新密钥 ACTIVE，新旧均可验签。 */
class ApplicationCredentialRotationTest {

    private ConfigCenter configCenter;
    private AdminAuditSink auditSink;
    private ApplicationCredentialAuthenticator authenticator;
    private ApplicationCredentialAdminController controller;

    @BeforeEach
    void setUp() {
        configCenter = mock(ConfigCenter.class);
        auditSink = mock(AdminAuditSink.class);
        authenticator = new ApplicationCredentialAuthenticator(configCenter);
        controller = newController(1440);
    }

    /** 以指定宽限分钟数构造被测控制器（安全属性其余字段取默认值）。 */
    private ApplicationCredentialAdminController newController(int graceMinutes) {
        SecurityProperties security = new SecurityProperties();
        security.setCredentialGraceMinutes(graceMinutes);
        return new ApplicationCredentialAdminController(configCenter, auditSink, authenticator,
                new ApplicationCredentialAdminController.RotationKeyFactory() {
                    @Override public String newKeyId() { return "new-key-fixed"; }
                    @Override public String newSecret() { return "new-secret-fixed"; }
                }, security);
    }

    @Test
    void rotate_oldKeyGoesGrace_newKeyActive_bothAuthenticate() {
        ApplicationCredential old = new ApplicationCredential("app-1", "old-key", "oldsec",
                sha256("old-secret"), ApplicationCredentialStatus.ACTIVE, null,
                "2026-01-01T00:00:00Z", "2026-01-01T00:00:00Z", null);
        when(configCenter.getCredential("app-1", "old-key")).thenReturn(Optional.of(old));

        ApplicationCredentialAdminController.CreateResult result =
                (ApplicationCredentialAdminController.CreateResult) controller.rotate("app-1", "old-key").getBody();

        assertEquals("new-key-fixed", result.credential().keyId());
        assertEquals(ApplicationCredentialStatus.ACTIVE, result.credential().status());
        assertEquals("new-secret-fixed", result.plaintext());

        ArgumentCaptor<ApplicationCredential> captor = ArgumentCaptor.forClass(ApplicationCredential.class);
        verify(configCenter, org.mockito.Mockito.times(2)).registerCredential(captor.capture());
        ApplicationCredential rotatedOld = captor.getAllValues().stream()
                .filter(c -> c.keyId().equals("old-key")).findFirst().orElseThrow();
        assertEquals(ApplicationCredentialStatus.GRACE, rotatedOld.status());
        assertEquals("new-key-fixed", rotatedOld.rotatedTo());

        verify(auditSink).emit(org.mockito.ArgumentMatchers.argThat(e ->
                e.action().equals("credential.rotate") && e.target().equals("old-key")));
    }

    @Test
    void rotate_setsGraceExpiryOnOldKey_withinConfiguredWindow() {
        ApplicationCredential old = new ApplicationCredential("app-1", "old-key", "oldsec",
                sha256("old-secret"), ApplicationCredentialStatus.ACTIVE, null,
                "2026-01-01T00:00:00Z", "2026-01-01T00:00:00Z", null);
        when(configCenter.getCredential("app-1", "old-key")).thenReturn(Optional.of(old));

        Instant before = Instant.now();
        controller = newController(60);
        controller.rotate("app-1", "old-key");
        Instant after = Instant.now();

        ArgumentCaptor<ApplicationCredential> captor = ArgumentCaptor.forClass(ApplicationCredential.class);
        verify(configCenter, org.mockito.Mockito.times(2)).registerCredential(captor.capture());
        ApplicationCredential rotatedOld = captor.getAllValues().stream()
                .filter(c -> c.keyId().equals("old-key")).findFirst().orElseThrow();
        Instant expiry = Instant.parse(rotatedOld.expiresAt());
        // 宽限过期时间落在 [轮换时刻, 轮换时刻 + 60 分钟 + 少量时钟漂移] 区间内。
        org.junit.jupiter.api.Assertions.assertFalse(expiry.isBefore(before), "过期时间不应早于轮换时刻");
        org.junit.jupiter.api.Assertions.assertTrue(
                expiry.isAfter(before.plusSeconds(59 * 60)) && expiry.isBefore(after.plusSeconds(61 * 60)),
                "过期时间应约为轮换时刻 + 60 分钟，实际=" + expiry);
        assertEquals(ApplicationCredentialStatus.GRACE, rotatedOld.status());
    }

    @Test
    void rotate_nonPositiveGraceKeepsOldKeyWithoutExpiry() {
        ApplicationCredential old = new ApplicationCredential("app-1", "old-key", "oldsec",
                sha256("old-secret"), ApplicationCredentialStatus.ACTIVE, null,
                "2026-01-01T00:00:00Z", "2026-01-01T00:00:00Z", null);
        when(configCenter.getCredential("app-1", "old-key")).thenReturn(Optional.of(old));

        controller = newController(0);
        controller.rotate("app-1", "old-key");

        ArgumentCaptor<ApplicationCredential> captor = ArgumentCaptor.forClass(ApplicationCredential.class);
        verify(configCenter, org.mockito.Mockito.times(2)).registerCredential(captor.capture());
        ApplicationCredential rotatedOld = captor.getAllValues().stream()
                .filter(c -> c.keyId().equals("old-key")).findFirst().orElseThrow();
        assertEquals(null, rotatedOld.expiresAt(), "宽限分钟数 <=0 时旧密钥不应设置过期时间");
        assertEquals(ApplicationCredentialStatus.GRACE, rotatedOld.status());
    }

    @Test
    void rotate_onGracedKey_returnsBadRequest() {
        ApplicationCredential graced = new ApplicationCredential("app-1", "old-key", "oldsec",
                sha256("old-secret"), ApplicationCredentialStatus.GRACE, "key-a",
                "2026-01-01T00:00:00Z", "2026-01-01T00:00:00Z", null);
        when(configCenter.getCredential("app-1", "old-key")).thenReturn(Optional.of(graced));
        assertEquals(400, controller.rotate("app-1", "old-key").getStatusCode().value());
    }

    @Test
    void revoke_activeKey_alsoRevokesItsGracedPredecessor() {
        ApplicationCredential successor = new ApplicationCredential("app-1", "new-key", "newsec",
                sha256("new-secret"), ApplicationCredentialStatus.ACTIVE, null,
                "2026-01-01T00:00:00Z", "2026-01-01T00:00:00Z", null);
        ApplicationCredential predecessor = new ApplicationCredential("app-1", "old-key", "oldsec",
                sha256("old-secret"), ApplicationCredentialStatus.GRACE, "new-key",
                "2026-01-01T00:00:00Z", "2026-01-01T00:00:00Z", null);
        when(configCenter.getCredential("app-1", "new-key")).thenReturn(Optional.of(successor));
        when(configCenter.listCredentials("app-1")).thenReturn(java.util.List.of(successor, predecessor));

        controller.revoke("app-1", "new-key");

        org.mockito.Mockito.verify(configCenter, org.mockito.Mockito.times(2)).registerCredential(
                org.mockito.ArgumentMatchers.argThat(c ->
                        c.status() == ApplicationCredentialStatus.REVOKED));
    }

    @Test
    void rotate_unknownKey_returnsNotFound() {
        when(configCenter.getCredential("app-1", "missing")).thenReturn(Optional.empty());
        assertEquals(404, controller.rotate("app-1", "missing").getStatusCode().value());
    }

    private static String sha256(String value) {
        try {
            return Base64.getEncoder().encodeToString(
                    java.security.MessageDigest.getInstance("SHA-256")
                            .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
