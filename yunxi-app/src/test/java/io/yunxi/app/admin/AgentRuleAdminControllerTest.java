package io.yunxi.app.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.AgentRule;
import io.yunxi.definition.Tenant;
import io.yunxi.observability.AdminAuditSink;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** 规则管理契约：租户校验、类型校验、经 ConfigCenter 写入并留审计。 */
class AgentRuleAdminControllerTest {

    private final ConfigCenter configCenter = mock(ConfigCenter.class);
    private final AdminAuditSink auditSink = mock(AdminAuditSink.class);
    private final AgentRuleAdminController controller =
            new AgentRuleAdminController(configCenter, auditSink);

    @Test
    void createPersistsRuleAndEmitsAudit() {
        when(configCenter.getTenant("t1")).thenReturn(Optional.of(Tenant.active("t1", "t1")));
        when(configCenter.findAgentRule("t1", "always-a")).thenReturn(Optional.empty());

        var response = controller.create(request("t1", "always-a", "ALWAYS", true, "body"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(configCenter).registerAgentRule(argThat(rule -> rule.tenantId().equals("t1")
                && rule.name().equals("always-a")
                && rule.type() == AgentRule.RuleType.ALWAYS
                && rule.enabled() && rule.content().equals("body")));
        verify(auditSink).emit(any());
    }

    @Test
    void listRequiresRegisteredTenant() {
        when(configCenter.getTenant("missing")).thenReturn(Optional.empty());

        assertThat(controller.list("missing").getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void invalidTypeIsRejectedBeforeWrite() {
        when(configCenter.getTenant("t1")).thenReturn(Optional.of(Tenant.active("t1", "t1")));

        var response = controller.create(request("t1", "bad", "UNKNOWN", true, "body"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        verify(configCenter, never()).registerAgentRule(any());
    }

    @Test
    void duplicateCreateIsRejected() {
        when(configCenter.getTenant("t1")).thenReturn(Optional.of(Tenant.active("t1", "t1")));
        when(configCenter.findAgentRule("t1", "always-a"))
                .thenReturn(Optional.of(existing("t1", "always-a")));

        var response = controller.create(request("t1", "always-a", "ALWAYS", true, "body"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void updateReplacesAndDeleteRemoves() {
        when(configCenter.getTenant("t1")).thenReturn(Optional.of(Tenant.active("t1", "t1")));
        when(configCenter.findAgentRule("t1", "always-a"))
                .thenReturn(Optional.of(existing("t1", "always-a")));
        when(configCenter.listAgentRules("t1"))
                .thenReturn(List.of(existing("t1", "always-a")));

        assertThat(controller.list("t1").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(controller.update("always-a", request("t1", "always-a", "ALWAYS", false, "updated"))
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(configCenter).registerAgentRule(argThat(rule -> !rule.enabled()
                && rule.content().equals("updated")));

        assertThat(controller.delete("always-a", "t1").getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(configCenter).removeAgentRule("t1", "always-a");
    }

    private static AgentRuleAdminController.RuleRequest request(String tenantId, String name,
            String type, boolean enabled, String content) {
        return new AgentRuleAdminController.RuleRequest(
                tenantId, name, type, "desc", enabled, content);
    }

    private static AgentRule existing(String tenantId, String name) {
        return new AgentRule(tenantId, name, AgentRule.RuleType.ALWAYS, "desc", true,
                "body", "2026-12-12T00:00:00Z");
    }
}
