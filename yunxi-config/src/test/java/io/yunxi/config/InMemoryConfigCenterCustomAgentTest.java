package io.yunxi.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.CustomAgentDefinition;
import io.yunxi.definition.CustomAgentVersion;
import org.junit.jupiter.api.Test;

/** 自定义 Agent 存储契约：head 按租户隔离，版本只追加且不可覆盖。 */
class InMemoryConfigCenterCustomAgentTest {

    @Test
    void headAndVersionsAreTenantScoped() {
        InMemoryConfigCenter configCenter = new InMemoryConfigCenter();
        configCenter.registerCustomAgent(head("custom.t1.a", "t1"));
        configCenter.registerCustomAgent(head("custom.t2.a", "t2"));
        configCenter.registerCustomAgentVersion(version("custom.t1.a", 1));
        configCenter.registerCustomAgentVersion(version("custom.t1.a", 2));

        assertThat(configCenter.listCustomAgents("t1"))
                .extracting(CustomAgentDefinition::agentId)
                .containsExactly("custom.t1.a");
        assertThat(configCenter.listCustomAgentVersions("custom.t1.a"))
                .extracting(CustomAgentVersion::version)
                .containsExactly(1, 2);
        assertThat(configCenter.findCustomAgent("custom.t2.a")).isPresent();
    }

    @Test
    void duplicateVersionWithDifferentContentIsRejected() {
        InMemoryConfigCenter configCenter = new InMemoryConfigCenter();
        configCenter.registerCustomAgentVersion(version("custom.t1.a", 1));

        CustomAgentVersion conflicting = new CustomAgentVersion(
                "custom.t1.a", 1,
                new AgentSpec(new AgentSpec.Identity("custom.t1.a", "其他", "其他"),
                        null, null, null, null, null, null, null, null),
                CustomAgentDefinition.Status.PUBLISHED, "other", "2026-12-12T00:00:01Z", "other", null);

        assertThatThrownBy(() -> configCenter.registerCustomAgentVersion(conflicting))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static CustomAgentDefinition head(String agentId, String tenantId) {
        return new CustomAgentDefinition(agentId,
                new AgentSpec(new AgentSpec.Identity(agentId, "n", "d"),
                        null, null, null, null, null, null, null, null),
                CustomAgentDefinition.Status.DRAFT, tenantId, 0,
                "admin", "2026-12-12T00:00:00Z", "2026-12-12T00:00:00Z", null);
    }

    private static CustomAgentVersion version(String agentId, int version) {
        return new CustomAgentVersion(agentId, version,
                new AgentSpec(new AgentSpec.Identity(agentId, "n", "d"),
                        null, null, null, null, null, null, null, null),
                CustomAgentDefinition.Status.PUBLISHED,
                "admin", "2026-12-12T00:00:00Z", "v" + version, null);
    }
}
