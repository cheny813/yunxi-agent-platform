package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.ApplicationCredential;
import io.yunxi.definition.ApplicationCredentialStatus;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** 应用凭证验签契约：ACTIVE 通过、GRACE 宽限期通过、REVOKED/不存在拒绝，恒定时间比较。 */
class ApplicationCredentialAuthenticatorTest {

    private ConfigCenter configCenter;
    private ApplicationCredentialAuthenticator authenticator;

    @BeforeEach
    void setUp() {
        configCenter = Mockito.mock(ConfigCenter.class);
        authenticator = new ApplicationCredentialAuthenticator(configCenter);
    }

    @Test
    void activeCredential_matchingSecret_authenticates() {
        Mockito.when(configCenter.getCredentialDirect("app-1", "key-1")).thenAnswer(inv -> configCenter.getCredential("app-1", "key-1"));
        Mockito.when(configCenter.getCredential("app-1", "key-1"))
                .thenReturn(Optional.of(credential(ApplicationCredentialStatus.ACTIVE)));
        assertTrue(authenticator.authenticate("app-1", "key-1", "secret"));
    }

    @Test
    void activeCredential_wrongSecret_rejects() {
        Mockito.when(configCenter.getCredentialDirect("app-1", "key-1")).thenAnswer(inv -> configCenter.getCredential("app-1", "key-1"));
        Mockito.when(configCenter.getCredential("app-1", "key-1"))
                .thenReturn(Optional.of(credential(ApplicationCredentialStatus.ACTIVE)));
        assertFalse(authenticator.authenticate("app-1", "key-1", "wrong"));
    }

    @Test
    void graceCredential_matchingSecret_authenticates() {
        Mockito.when(configCenter.getCredentialDirect("app-1", "key-1")).thenAnswer(inv -> configCenter.getCredential("app-1", "key-1"));
        Mockito.when(configCenter.getCredential("app-1", "key-1"))
                .thenReturn(Optional.of(credential(ApplicationCredentialStatus.GRACE)));
        assertTrue(authenticator.authenticate("app-1", "key-1", "secret"));
    }

    @Test
    void revokedCredential_rejectsEvenWithCorrectSecret() {
        Mockito.when(configCenter.getCredentialDirect("app-1", "key-1")).thenAnswer(inv -> configCenter.getCredential("app-1", "key-1"));
        Mockito.when(configCenter.getCredential("app-1", "key-1"))
                .thenReturn(Optional.of(credential(ApplicationCredentialStatus.REVOKED)));
        assertFalse(authenticator.authenticate("app-1", "key-1", "secret"));
    }

    @Test
    void unknownKey_rejects() {
        Mockito.when(configCenter.getCredentialDirect("app-1", "key-1")).thenAnswer(inv -> configCenter.getCredential("app-1", "key-1"));
        Mockito.when(configCenter.getCredential("app-1", "key-1")).thenReturn(Optional.empty());
        assertFalse(authenticator.authenticate("app-1", "key-1", "secret"));
    }

    @Test
    void successfulVerificationIncrementsUsageMetric() {
        Mockito.when(configCenter.getCredentialDirect("app-1", "key-1")).thenAnswer(inv -> configCenter.getCredential("app-1", "key-1"));
        Mockito.when(configCenter.getCredential("app-1", "key-1"))
                .thenReturn(Optional.of(credential(ApplicationCredentialStatus.ACTIVE)));
        io.yunxi.observability.MetricRegistry metrics = Mockito.mock(io.yunxi.observability.MetricRegistry.class);
        ApplicationCredentialAuthenticator withMetrics = new ApplicationCredentialAuthenticator(configCenter, metrics);

        assertTrue(withMetrics.authenticate("app-1", "key-1", "secret"));
        Mockito.verify(metrics).incrementCounter("credential.verify.success");
    }

    @Test
    void failedVerificationDoesNotIncrementUsageMetric() {
        Mockito.when(configCenter.getCredentialDirect("app-1", "key-1")).thenAnswer(inv -> configCenter.getCredential("app-1", "key-1"));
        Mockito.when(configCenter.getCredential("app-1", "key-1"))
                .thenReturn(Optional.of(credential(ApplicationCredentialStatus.ACTIVE)));
        io.yunxi.observability.MetricRegistry metrics = Mockito.mock(io.yunxi.observability.MetricRegistry.class);
        ApplicationCredentialAuthenticator withMetrics = new ApplicationCredentialAuthenticator(configCenter, metrics);

        assertFalse(withMetrics.authenticate("app-1", "key-1", "wrong"));
        Mockito.verify(metrics, Mockito.never()).incrementCounter(org.mockito.ArgumentMatchers.anyString());
    }

    private static ApplicationCredential credential(ApplicationCredentialStatus status) {
        return new ApplicationCredential("app-1", "key-1", "secret", sha256("secret"), status,
                null, "2026-01-01T00:00:00Z", "2026-01-01T00:00:00Z", null);
    }

    private static String sha256(String value) {
        try {
            return Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
