package io.yunxi.app;

import io.yunxi.app.admin.ApplicationCredentialAdminController;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.ApplicationCredential;
import io.yunxi.definition.ApplicationCredentialStatus;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** 凭证管理端点契约：创建返回明文一次、列示不含明文、撤销转 REVOKED。 */
class ApplicationCredentialAdminControllerTest {

    private ConfigCenter configCenter;
    private AdminAuditSink auditSink;
    private ApplicationCredentialAdminController controller;

    @BeforeEach
    void setUp() {
        configCenter = mock(ConfigCenter.class);
        auditSink = mock(AdminAuditSink.class);
        controller = new ApplicationCredentialAdminController(configCenter, auditSink,
                new ApplicationCredentialAuthenticator(configCenter),
                new ApplicationCredentialAdminController.RotationKeyFactory() {
                    @Override public String newKeyId() { return "key-2"; }
                    @Override public String newSecret() { return "secret-2"; }
                }, new SecurityProperties());
    }

    @Test
    void create_returnsPlaintextOnce_andPersistsHashOnly() {
        when(configCenter.registerCredentialIfAbsent(any(ApplicationCredential.class))).thenReturn(true);

        ResponseEntity<Object> response = controller.create(
                new ApplicationCredentialAdminController.CreateRequest("app-1", "key-1"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        ApplicationCredentialAdminController.CreateResult body =
                (ApplicationCredentialAdminController.CreateResult) response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.plaintext()).isEqualTo("secret-2");
        assertThat(body.credential().secretHash()).isNotEqualTo("secret-2");
        verify(configCenter).registerCredentialIfAbsent(any(ApplicationCredential.class));
        verify(auditSink).emit(org.mockito.ArgumentMatchers.argThat(e ->
                e.action().equals("credential.create") && e.target().equals("key-1")));
    }

    @Test
    void create_onDuplicateKey_returnsConflict() {
        when(configCenter.registerCredentialIfAbsent(any(ApplicationCredential.class))).thenReturn(false);

        ResponseEntity<Object> response = controller.create(
                new ApplicationCredentialAdminController.CreateRequest("app-1", "key-1"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void list_returnsCredentialsWithoutPlaintext() {
        ApplicationCredential c = ApplicationCredential.active("app-1", "key-1", "abcd", "hash");
        when(configCenter.listCredentials("app-1")).thenReturn(List.of(c));

        List<ApplicationCredential> result = controller.list("app-1");

        assertThat(result).hasSize(1);
        assertThat(result.get(0).secretHash()).isEqualTo("hash");
    }

    @Test
    void revoke_transitionsToRevoked() {
        ApplicationCredential active = ApplicationCredential.active("app-1", "key-1", "abcd", "hash");
        when(configCenter.getCredential("app-1", "key-1")).thenReturn(Optional.of(active));

        ResponseEntity<Object> response = controller.revoke("app-1", "key-1");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(configCenter).registerCredential(org.mockito.ArgumentMatchers.argThat(c ->
                c.status() == ApplicationCredentialStatus.REVOKED));
    }

    @Test
    void revoke_unknownKey_returnsNotFound() {
        when(configCenter.getCredential("app-1", "missing")).thenReturn(Optional.empty());
        assertThat(controller.revoke("app-1", "missing").getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

}
