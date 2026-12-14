package io.yunxi.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.CustomAgentDefinition;
import io.yunxi.definition.CustomAgentVersion;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** 自定义 Agent 契约：命名空间强制、共享发布门禁、版本只追加、回滚需重验。 */
class CustomAgentCatalogTest {

    private final ConfigCenter configCenter = mock(ConfigCenter.class);
    private final AgentSpecPublishGate securityGate = mock(AgentSpecPublishGate.class);
    private final CustomAgentCatalog catalog = new CustomAgentCatalog(configCenter, securityGate);

    @Test
    void saveForcesCustomNamespace() {
        when(configCenter.findCustomAgent("custom.t1.a")).thenReturn(Optional.empty());

        CustomAgentDefinition saved = catalog.save(new CustomAgentCatalog.SaveRequest(
                "t1", "a", new io.yunxi.definition.YamlSpecCodec().encode(spec("manual.agent")), "admin"));

        assertThat(saved.agentId()).isEqualTo("custom.t1.a");
        assertThat(saved.status()).isEqualTo(CustomAgentDefinition.Status.DRAFT);
        verify(configCenter).registerCustomAgent(argThat(def -> def.spec().identity().agentId()
                .equals("custom.t1.a") && def.tenantId().equals("t1")));
    }

    /** 原始 YAML 文本（含注释与排版）随草稿持久化，管理端编辑回填不再经 spec 往返丢失注释。 */
    @Test
    void savePreservesRawYamlText() {
        when(configCenter.findCustomAgent("custom.t1.a")).thenReturn(Optional.empty());
        String rawYaml = "# 用户注释\nidentity:\n  agentId: custom.t1.a\n";

        CustomAgentDefinition saved = catalog.save(
                new CustomAgentCatalog.SaveRequest("t1", "a", rawYaml, "admin"));

        assertThat(saved.rawYaml()).isEqualTo(rawYaml);
    }

    /** 发布把原文带入版本行与 head；回滚从目标版本恢复原文。 */
    @Test
    void publishAndRollbackCarryRawYaml() {
        String rawYaml = "# 带注释的原文\nidentity:\n  agentId: custom.t1.a\n";
        when(configCenter.findCustomAgent("custom.t1.a"))
                .thenReturn(Optional.of(new CustomAgentDefinition(
                        "custom.t1.a", spec("custom.t1.a"), CustomAgentDefinition.Status.DRAFT, "t1",
                        0, "admin", "2026-12-12T00:00:00Z", "2026-12-12T00:00:00Z", rawYaml)));

        CustomAgentDefinition published = catalog.publish("custom.t1.a", "admin", "first");
        org.mockito.ArgumentCaptor<CustomAgentVersion> versionCaptor =
                org.mockito.ArgumentCaptor.forClass(CustomAgentVersion.class);
        verify(configCenter).registerCustomAgentVersion(versionCaptor.capture());
        assertThat(versionCaptor.getValue().rawYaml()).isEqualTo(rawYaml);
        assertThat(published.rawYaml()).isEqualTo(rawYaml);

        when(configCenter.listCustomAgentVersions("custom.t1.a"))
                .thenReturn(List.of(versionCaptor.getValue()));
        CustomAgentDefinition restored = catalog.rollback("custom.t1.a", 1, "admin", "revert");
        assertThat(restored.rawYaml()).isEqualTo(rawYaml);
    }

    /** 回滚目标版本缺原文（历史数据）时 rawYaml 为 null，前端回退 spec 序列化。 */
    @Test
    void rollbackWithoutRawYamlLeavesNull() {
        CustomAgentVersion legacy = new CustomAgentVersion(
                "custom.t1.a", 2, spec("custom.t1.a"), CustomAgentDefinition.Status.PUBLISHED,
                "admin", "2026-12-12T00:00:00Z", "rollback", null);
        when(configCenter.findCustomAgent("custom.t1.a"))
                .thenReturn(Optional.of(head(CustomAgentDefinition.Status.PUBLISHED, 3)));
        when(configCenter.listCustomAgentVersions("custom.t1.a")).thenReturn(List.of(legacy));

        CustomAgentDefinition restored = catalog.rollback("custom.t1.a", 2, "admin", "revert");
        assertThat(restored.rawYaml()).isNull();
    }

    /** 旧持久化行（无 rawYaml 键）反序列化为 null，不拒载——存量数据兼容。 */
    @Test
    void jacksonDeserializesLegacyJsonWithoutRawYaml() throws Exception {
        com.fasterxml.jackson.databind.ObjectMapper mapper =
                new com.fasterxml.jackson.databind.ObjectMapper();
        String legacyJson = "{\"agentId\":\"custom.t1.a\",\"spec\":{\"identity\":{\"agentId\":"
                + "\"custom.t1.a\",\"name\":\"n\",\"description\":\"d\"}},\"status\":\"DRAFT\","
                + "\"tenantId\":\"t1\",\"version\":0,\"createdBy\":\"admin\","
                + "\"createdAt\":\"2026-12-12T00:00:00Z\",\"updatedAt\":\"2026-12-12T00:00:00Z\"}";
        CustomAgentDefinition parsed = mapper.readValue(legacyJson, CustomAgentDefinition.class);
        assertThat(parsed.rawYaml()).isNull();
    }

    @Test
    void publishRunsSharedGateAndAppendsVersion() {
        when(configCenter.findCustomAgent("custom.t1.a"))
                .thenReturn(Optional.of(head(CustomAgentDefinition.Status.DRAFT, 0)));

        CustomAgentDefinition published = catalog.publish("custom.t1.a", "admin", "first");

        verify(securityGate).validatePublishableSpec(any(), anyString());
        verify(configCenter).registerCustomAgentVersion(argThat(version -> version.version() == 1
                && version.operator().equals("admin")));
        verify(configCenter).registerCustomAgent(argThat(def -> def.status()
                == CustomAgentDefinition.Status.PUBLISHED));
        assertThat(published.status()).isEqualTo(CustomAgentDefinition.Status.PUBLISHED);
        assertThat(published.version()).isEqualTo(1);
    }

    @Test
    void publishRejectsWhenSharedGateRejects() {
        when(configCenter.findCustomAgent("custom.t1.a"))
                .thenReturn(Optional.of(head(CustomAgentDefinition.Status.DRAFT, 0)));
        doThrow(new IllegalArgumentException("工具越权"))
                .when(securityGate).validatePublishableSpec(any(), anyString());

        assertThatThrownBy(() -> catalog.publish("custom.t1.a", "admin", "bad"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("工具越权");
        verify(configCenter, never()).registerCustomAgentVersion(any());
    }

    @Test
    void rollbackRestoresPublishedVersionAndRechecks() {
        CustomAgentVersion target = new CustomAgentVersion(
                "custom.t1.a", 2, spec("custom.t1.a"), CustomAgentDefinition.Status.PUBLISHED,
                "admin", "2026-12-12T00:00:00Z", "rollback", null);
        when(configCenter.findCustomAgent("custom.t1.a"))
                .thenReturn(Optional.of(head(CustomAgentDefinition.Status.PUBLISHED, 3)));
        when(configCenter.listCustomAgentVersions("custom.t1.a")).thenReturn(List.of(target));

        CustomAgentDefinition restored = catalog.rollback("custom.t1.a", 2, "admin", "revert");

        verify(securityGate).validatePublishableSpec(any(), anyString());
        assertThat(restored.version()).isEqualTo(2);
        assertThat(restored.status()).isEqualTo(CustomAgentDefinition.Status.PUBLISHED);
    }

    private static CustomAgentDefinition head(CustomAgentDefinition.Status status, int version) {
        return new CustomAgentDefinition("custom.t1.a", spec("custom.t1.a"), status, "t1",
                version, "admin", "2026-12-12T00:00:00Z", "2026-12-12T00:00:00Z", null);
    }

    private static AgentSpec spec(String agentId) {
        return new AgentSpec(
                new AgentSpec.Identity(agentId, "自定义助手", "描述"),
                null, null, null,
                new AgentSpec.PermissionConfig(
                        new AgentSpec.PermissionConfig.ToolGate(true, List.of()),
                        null, List.of("read"), List.of()),
                null, null, null, null);
    }
}
