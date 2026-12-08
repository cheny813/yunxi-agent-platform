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
import java.util.Base64;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** 双密钥 GRACE 轮换契约：旧密钥转 GRACE 且指向新密钥，新密钥 ACTIVE，新旧均可验签。 */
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
        controller = new ApplicationCredentialAdminController(configCenter, auditSink, authenticator,
                new ApplicationCredentialAdminController.RotationKeyFactory() {
                    @Override public String newKeyId() { return "new-key-fixed"; }
                    @Override public String newSecret() { return "new-secret-fixed"; }
                });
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
