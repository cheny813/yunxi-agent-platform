package io.yunxi.runtime;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.CustomAgentDefinition;
import io.yunxi.definition.DefaultAgentSpecValidator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** 发布期子 Agent 引用合法性：存在/PUBLISHED/同租户/非自引用/无环，任一不满足即 fail-closed。 */
class SubagentReferenceValidationTest {

    private static final AgentSpec.PermissionConfig PERMISSION =
            new AgentSpec.PermissionConfig(null, null, List.of("read"), null);

    /** 已发布 spec 登记表，模拟 ConfigCenter 的 PUBLISHED 投影；键为 canonical agentId。 */
    private final Map<String, AgentSpec> published = new HashMap<>();

    private AgentSpecPublishGate gate() {
        return new AgentSpecPublishGate(
                new DefaultAgentSpecValidator(), () -> Set.of(), id -> Optional.ofNullable(published.get(id)));
    }

    private static AgentSpec parent(String agentId, String refAgentId) {
        return new AgentSpec(
                new AgentSpec.Identity(agentId, "parent", "d"),
                null, null, null, PERMISSION, null,
                new AgentSpec.SubagentsConfig(List.of(new AgentSpec.SubagentSpec(
                        "helper", "d", null, null, null, null, null, null, null, refAgentId))),
                null, null);
    }

    private void register(String agentId, String refAgentId) {
        published.put(agentId, parent(agentId, refAgentId));
    }

    @Test
    void validSameTenantReference_passes() {
        register("custom.t1.helper", null);
        AgentSpec spec = parent("custom.t1.parent", "custom.t1.helper");

        assertDoesNotThrow(() -> gate().validatePublishableSpec(spec, "发布门禁"));
    }

    @Test
    void crossTenantReference_rejected() {
        register("custom.t2.helper", null);
        AgentSpec spec = parent("custom.t1.parent", "custom.t2.helper");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> gate().validatePublishableSpec(spec, "发布门禁"));
        assertTrue(e.getMessage().contains("租户"), e.getMessage());
    }

    @Test
    void missingOrUnpublishedReference_rejected() {
        AgentSpec spec = parent("custom.t1.parent", "custom.t1.gone");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> gate().validatePublishableSpec(spec, "发布门禁"));
        assertTrue(e.getMessage().contains("custom.t1.gone"), e.getMessage());
        assertTrue(e.getMessage().contains("PUBLISHED"), e.getMessage());
    }

    @Test
    void selfReference_rejected() {
        AgentSpec spec = parent("custom.t1.parent", "custom.t1.parent");
        register("custom.t1.parent", "custom.t1.parent");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> gate().validatePublishableSpec(spec, "发布门禁"));
        assertTrue(e.getMessage().contains("自引用") || e.getMessage().contains("环"), e.getMessage());
    }

    @Test
    void cyclicReference_rejected() {
        register("custom.t1.b", "custom.t1.a");
        AgentSpec a = parent("custom.t1.a", "custom.t1.b");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> gate().validatePublishableSpec(a, "发布门禁"));
        assertTrue(e.getMessage().contains("环"), e.getMessage());
    }

    @Test
    void referenceToNonCustomNamespace_rejected() {
        AgentSpec spec = parent("custom.t1.parent", "packaged-agent");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> gate().validatePublishableSpec(spec, "发布门禁"));
        assertTrue(e.getMessage().contains("custom."), e.getMessage());
    }

    @Test
    void inlineSubagentSkipsReferenceResolution() {
        AgentSpec spec = new AgentSpec(
                new AgentSpec.Identity("custom.t1.parent", "parent", "d"),
                null, null, null, PERMISSION, null,
                new AgentSpec.SubagentsConfig(List.of(new AgentSpec.SubagentSpec(
                        "helper", "d", "system prompt", null, null, null, null, null, "SUBAGENT", null))),
                null, null);

        assertDoesNotThrow(() -> gate().validatePublishableSpec(spec, "发布门禁"));
    }

    @Test
    void tenantIdOfCustomAgentId_parsesCorrectly() {
        assertTrue("t1".equals(CustomAgentDefinition.tenantIdOf("custom.t1.helper")));
    }
}
