package io.yunxi.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yunxi.app.admin.PermissionRuleAdminController;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.AgentPermissionRule;
import io.yunxi.definition.AgentPermissionRuleset;
import io.yunxi.definition.PermissionRuleBehavior;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import io.yunxi.observability.MetricRegistry;
import io.yunxi.observability.MetricSnapshot;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 长期权限规则复核面契约：tenantId 必填（租户维度）、规则撤销 = 等价规则移除 +
 * 空集摘除 ConfigCenter 条目 + {@code permission.rule.change} 审计 + 热重建。
 * 认证 / RBAC 由 E2E 全量上下文覆盖（{@code /v1/admin/**} 仅 ROLE_PLATFORM_ADMIN）。
 */
class PermissionRuleAdminControllerTest {

    private final ConfigCenter configCenter = mock(ConfigCenter.class);
    private final AgentCapabilityChangeNotifier capabilityNotifier = mock(AgentCapabilityChangeNotifier.class);
    private final AtomicReference<AdminAuditEvent> audit = new AtomicReference<>();
    private final RecordingMetrics metrics = new RecordingMetrics();

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new PermissionRuleAdminController(
                        configCenter, capabilityNotifier, providerOf(new AdminAuditSink() {
                            @Override
                            public void emit(AdminAuditEvent event) {
                                audit.set(event);
                            }

                            @Override
                            public List<AdminAuditEvent> query(io.yunxi.observability.AdminAuditQuery query) {
                                return List.of();
                            }
                        }),
                        providerOf(metrics)))
                .setMessageConverters(new MappingJackson2HttpMessageConverter())
                .build();
    }

    @Test
    void listReturnsRulesOfRuleset() throws Exception {
        when(configCenter.getPermissionRuleset("agent-1")).thenReturn(Optional.of(
                new AgentPermissionRuleset("agent-1", List.of(
                        rule("shell", PermissionRuleBehavior.ALLOW),
                        rule("rm", PermissionRuleBehavior.DENY)),
                        "2026-12-10T00:00:00Z")));

        mvc.perform(get("/v1/admin/agents/agent-1/permission-rules")
                        .param("tenantId", "tenant-a"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].toolName").value("shell"))
                .andExpect(jsonPath("$[0].behavior").value("ALLOW"))
                .andExpect(jsonPath("$[1].toolName").value("rm"))
                .andExpect(jsonPath("$[1].behavior").value("DENY"));
    }

    @Test
    void listWithoutRulesetReturnsEmptyList() throws Exception {
        when(configCenter.getPermissionRuleset("agent-1")).thenReturn(Optional.empty());

        mvc.perform(get("/v1/admin/agents/agent-1/permission-rules")
                        .param("tenantId", "tenant-a"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void listRequiresTenantId() throws Exception {
        mvc.perform(get("/v1/admin/agents/agent-1/permission-rules")
                        .param("tenantId", " "))
                .andExpect(status().isBadRequest());
        verify(configCenter, never()).getPermissionRuleset(any());
    }

    @Test
    void revokeRemovesEquivalentRuleAndReprovisions() throws Exception {
        when(configCenter.getPermissionRuleset("agent-1")).thenReturn(Optional.of(
                new AgentPermissionRuleset("agent-1", List.of(
                        rule("shell", PermissionRuleBehavior.ALLOW),
                        rule("rm", PermissionRuleBehavior.DENY)),
                        "2026-12-10T00:00:00Z")));

        mvc.perform(delete("/v1/admin/agents/agent-1/permission-rules")
                        .param("tenantId", "tenant-a")
                        .param("toolName", "shell")
                        .param("behavior", "ALLOW"))
                .andExpect(status().isOk());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<AgentPermissionRuleset> captor =
                ArgumentCaptor.forClass(AgentPermissionRuleset.class);
        verify(configCenter).registerPermissionRuleset(captor.capture());
        assertThat(captor.getValue().rules()).hasSize(1);
        assertThat(captor.getValue().rules().get(0).toolName()).isEqualTo("rm");
        verify(capabilityNotifier).notifyChanged("agent-1");
        assertThat(audit.get().action()).isEqualTo("permission.rule.change");
        assertThat(audit.get().outcome()).isEqualTo("SUCCESS");
        assertThat(audit.get().payload()).containsEntry("agentId", "agent-1")
                .containsEntry("toolName", "shell")
                .containsEntry("behavior", "ALLOW");
    }

    @Test
    void revokeLastRuleRemovesConfigCenterEntry() throws Exception {
        // 规则集清空后摘除 ConfigCenter 条目：不留空壳，配置镜像不携带空条目。
        when(configCenter.getPermissionRuleset("agent-1")).thenReturn(Optional.of(
                new AgentPermissionRuleset("agent-1", List.of(
                        rule("shell", PermissionRuleBehavior.ALLOW)),
                        "2026-12-10T00:00:00Z")));

        mvc.perform(delete("/v1/admin/agents/agent-1/permission-rules")
                        .param("tenantId", "tenant-a")
                        .param("toolName", "shell")
                        .param("behavior", "ALLOW"))
                .andExpect(status().isOk());

        verify(configCenter).removePermissionRuleset("agent-1");
        verify(configCenter, never()).registerPermissionRuleset(any());
        verify(capabilityNotifier).notifyChanged("agent-1");
    }

    @Test
    void revokeMissingRuleYieldsNotFound() throws Exception {
        when(configCenter.getPermissionRuleset("agent-1")).thenReturn(Optional.of(
                new AgentPermissionRuleset("agent-1", List.of(
                        rule("rm", PermissionRuleBehavior.DENY)),
                        "2026-12-10T00:00:00Z")));

        mvc.perform(delete("/v1/admin/agents/agent-1/permission-rules")
                        .param("tenantId", "tenant-a")
                        .param("toolName", "shell")
                        .param("behavior", "ALLOW"))
                .andExpect(status().isNotFound());

        verify(configCenter, never()).registerPermissionRuleset(any());
        verify(configCenter, never()).removePermissionRuleset(any());
        verify(capabilityNotifier, never()).notifyChanged(any());
    }

    @Test
    void revokeRequiresToolNameAndValidBehavior() throws Exception {
        mvc.perform(delete("/v1/admin/agents/agent-1/permission-rules")
                        .param("tenantId", "tenant-a")
                        .param("behavior", "ALLOW"))
                .andExpect(status().isBadRequest());
        mvc.perform(delete("/v1/admin/agents/agent-1/permission-rules")
                        .param("tenantId", "tenant-a")
                        .param("toolName", "shell")
                        .param("behavior", "ASK"))
                .andExpect(status().isBadRequest());
        mvc.perform(delete("/v1/admin/agents/agent-1/permission-rules")
                        .param("tenantId", " "))
                .andExpect(status().isBadRequest());

        verify(configCenter, never()).registerPermissionRuleset(any());
        verify(capabilityNotifier, never()).notifyChanged(any());
    }

    private static AgentPermissionRule rule(String toolName, PermissionRuleBehavior behavior) {
        return new AgentPermissionRule("tenant-a", "agent-1", toolName, behavior, null,
                Instant.now().toString(), "admin");
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T value) {
        return new ObjectProvider<>() {
            @Override
            public T getObject() {
                return value;
            }

            @Override
            public T getIfAvailable() {
                return value;
            }

            @Override
            public T getIfUnique() {
                return value;
            }
        };
    }

    private static final class RecordingMetrics implements MetricRegistry {
        private final Map<String, Long> counters = new HashMap<>();

        @Override
        public void incrementCounter(String name) {
            counters.merge(name, 1L, Long::sum);
        }

        @Override
        public void recordGauge(String name, double value) {
            // 测试不涉及 gauge
        }

        @Override
        public MetricSnapshot snapshot() {
            return new MetricSnapshot(Map.copyOf(counters), Map.of(), Instant.now());
        }
    }
}
