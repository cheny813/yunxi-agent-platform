package io.yunxi.app.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.yunxi.app.AgentCapabilityChangeNotifier;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.CustomAgentDefinition;
import io.yunxi.definition.Tenant;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import io.yunxi.runtime.CustomAgentCatalog;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** 自定义 Agent 管理 API 契约：保存不装配，发布/回滚触发本实例精确重建。 */
class CustomAgentAdminControllerTest {

    private final CustomAgentCatalog catalog = mock(CustomAgentCatalog.class);
    private final AgentCapabilityChangeNotifier capabilityNotifier = mock(AgentCapabilityChangeNotifier.class);
    private final ConfigCenter configCenter = mock(ConfigCenter.class);
    private final AdminAuditSink auditSink = mock(AdminAuditSink.class);
    private final CustomAgentAdminController controller =
            new CustomAgentAdminController(catalog, capabilityNotifier, configCenter, auditSink);

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void saveDoesNotReprovision() {
        when(configCenter.getTenant("t1")).thenReturn(Optional.of(Tenant.active("t1", "Tenant A")));
        when(catalog.save(any())).thenReturn(definition());

        var response = controller.save(new CustomAgentAdminController.SaveRequest(
                "t1", "a", "identity:\n  name: A\n", "admin"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(capabilityNotifier, org.mockito.Mockito.never()).notifyChanged(any());
    }

    @Test
    void publishReprovisionsExactlyOneAgent() {
        when(configCenter.getTenant("t1")).thenReturn(Optional.of(Tenant.active("t1", "Tenant A")));
        when(catalog.publish("custom.t1.a", "admin", "note")).thenReturn(definition());

        var response = controller.publish("custom.t1.a",
                new CustomAgentAdminController.OperationRequest("admin", "note"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(capabilityNotifier).notifyChanged("custom.t1.a");
    }

    @Test
    void listFiltersByTenant() {
        when(configCenter.getTenant("t1")).thenReturn(Optional.of(Tenant.active("t1", "Tenant A")));
        when(catalog.list("t1")).thenReturn(List.of(definition()));

        var response = controller.list("t1");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((List<?>) response.getBody()).hasSize(1);
    }

    @Test
    void unregisteredTenantSaveRejectedBeforeCatalogWrite() {
        when(configCenter.getTenant("t1")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> controller.save(new CustomAgentAdminController.SaveRequest(
                "t1", "a", "identity:\n  name: A\n", "admin")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("租户未登记");
        verify(catalog, never()).save(any());
    }

    @Test
    void saveUsesAuthenticatedOperatorAndEmitsAdminAudit() {
        when(configCenter.getTenant("t1")).thenReturn(Optional.of(Tenant.active("t1", "Tenant A")));
        when(catalog.save(any())).thenReturn(definition());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("alice", "n/a", List.of()));

        var response = controller.save(new CustomAgentAdminController.SaveRequest(
                "t1", "a", "identity:\n  name: A\n", "spoofed"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        ArgumentCaptor<CustomAgentCatalog.SaveRequest> saved =
                ArgumentCaptor.forClass(CustomAgentCatalog.SaveRequest.class);
        verify(catalog).save(saved.capture());
        assertThat(saved.getValue().operator()).isEqualTo("alice");
        ArgumentCaptor<AdminAuditEvent> audit = ArgumentCaptor.forClass(AdminAuditEvent.class);
        verify(auditSink).emit(audit.capture());
        assertThat(audit.getValue().tenantId()).isEqualTo("t1");
        assertThat(audit.getValue().operator()).isEqualTo("alice");
        assertThat(audit.getValue().action()).isEqualTo("custom_agent.save");
        assertThat(audit.getValue().outcome()).isEqualTo("SUCCESS");
    }

    private static CustomAgentDefinition definition() {
        AgentSpec spec = new AgentSpec(
                new AgentSpec.Identity("custom.t1.a", "A", "desc"),
                null, null, null, null, null, null, null, null);
        return new CustomAgentDefinition("custom.t1.a", spec,
                CustomAgentDefinition.Status.DRAFT, "t1", 0,
                "admin", "2026-12-12T00:00:00Z", "2026-12-12T00:00:00Z", null);
    }
}
