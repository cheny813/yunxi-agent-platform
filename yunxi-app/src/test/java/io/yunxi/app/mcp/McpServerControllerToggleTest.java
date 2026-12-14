package io.yunxi.app.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

/** 管理端 MCP 启停与刷新契约：变更必须经协调源回写 Nacos 快照。 */
class McpServerControllerToggleTest {

    private final AdminAuditSink auditSink = mock(AdminAuditSink.class);

    @Test
    void setEnabledRewritesSnapshotWithNewFlag() {
        NacosMcpRegistrationSource source = mock(NacosMcpRegistrationSource.class);
        McpServerConfig cfg = new McpServerConfig();
        cfg.setName("demo");
        cfg.setEnabled(true);
        when(source.currentEntries()).thenReturn(List.of(cfg));

        var response = new McpServerController(source, auditSink).setEnabled("demo", false);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(source).register(argThat(value -> "demo".equals(value.getName()) && Boolean.FALSE.equals(value.getEnabled())));
    }

    @Test
    void listMasksHeadersAndEnvironment() {
        NacosMcpRegistrationSource source = mock(NacosMcpRegistrationSource.class);
        McpServerConfig cfg = new McpServerConfig();
        cfg.setName("demo");
        cfg.setHeaders(Map.of("Authorization", "Bearer secret-token"));
        cfg.setEnv(Map.of("API_KEY", "supersecretvalue"));
        when(source.currentEntries()).thenReturn(List.of(cfg));

        var view = new McpServerController(source, auditSink).list().get(0);

        assertThat(view.headers().get("Authorization")).doesNotContain("secret-token");
        assertThat(view.env().get("API_KEY")).doesNotContain("supersecretvalue");
    }

    @Test
    void listIncludesToolNamePrefix() {
        NacosMcpRegistrationSource source = mock(NacosMcpRegistrationSource.class);
        McpServerConfig cfg = new McpServerConfig();
        cfg.setName("memory");
        cfg.setToolNamePrefix("mem_");
        when(source.currentEntries()).thenReturn(List.of(cfg));

        var view = new McpServerController(source, auditSink).list().get(0);

        assertThat(view.toolNamePrefix()).isEqualTo("mem_");
    }

    @Test
    void setEnabledUnknownServerReturnsNotFound() {
        NacosMcpRegistrationSource source = mock(NacosMcpRegistrationSource.class);
        when(source.currentEntries()).thenReturn(List.of());

        var response = new McpServerController(source, auditSink).setEnabled("missing", true);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        verify(source, org.mockito.Mockito.never()).register(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void writesEmitAdminAuditForManagementQuery() {
        NacosMcpRegistrationSource source = mock(NacosMcpRegistrationSource.class);
        McpServerConfig cfg = new McpServerConfig();
        cfg.setName("demo");
        when(source.currentEntries()).thenReturn(List.of(cfg));
        McpServerController controller = new McpServerController(source, auditSink);

        controller.register("demo", cfg);
        controller.setEnabled("demo", false);
        controller.refresh("demo");
        controller.unregister("demo");

        ArgumentCaptor<AdminAuditEvent> events = ArgumentCaptor.forClass(AdminAuditEvent.class);
        verify(auditSink, times(4)).emit(events.capture());
        assertThat(events.getAllValues()).extracting(AdminAuditEvent::action)
                .containsExactly("mcp.register", "mcp.enabled", "mcp.refresh", "mcp.unregister");
        assertThat(events.getAllValues()).allMatch(event -> "system".equals(event.tenantId()));
        assertThat(events.getAllValues()).allMatch(event -> "demo".equals(event.target()));
    }

    @Test
    void refreshRepublishesExistingServer() {
        NacosMcpRegistrationSource source = mock(NacosMcpRegistrationSource.class);
        McpServerConfig cfg = new McpServerConfig();
        cfg.setName("demo");
        cfg.setEnabled(false);
        when(source.currentEntries()).thenReturn(List.of(cfg));

        var response = new McpServerController(source, auditSink).refresh("demo");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(source).register(argThat(value -> "demo".equals(value.getName()) && Boolean.FALSE.equals(value.getEnabled())));
    }
}
