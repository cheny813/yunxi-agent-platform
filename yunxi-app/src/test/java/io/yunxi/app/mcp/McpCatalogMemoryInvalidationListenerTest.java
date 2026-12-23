package io.yunxi.app.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.yunxi.app.AgentCapabilityChangeNotifier;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.AgentSpec;
import java.util.List;
import org.junit.jupiter.api.Test;

/** MCP 目录变更 → 受影响 Agent 统一能力真值刷新写入端契约。 */
class McpCatalogMemoryInvalidationListenerTest {

    @Test
    void catalogChangeNotifiesOnlySubscribedAgents() {
        ConfigCenter center = mock(ConfigCenter.class);
        when(center.listAgentSpecs()).thenReturn(List.of(
                spec("nutritionist", "nutrition-mcp"), spec("other", "demo")));
        AgentCapabilityChangeNotifier notifier = mock(AgentCapabilityChangeNotifier.class);

        new McpCatalogMemoryInvalidationListener(center, notifier)
                .onCatalogChanged(new McpCatalogChangedEvent("nutrition-mcp", true));

        verify(notifier, times(1)).notifyChanged("nutritionist");
        verify(notifier, times(1)).notifyChanged(anyString());
    }

    @Test
    void catalogChangeWithNoSubscribersDoesNotNotify() {
        ConfigCenter center = mock(ConfigCenter.class);
        when(center.listAgentSpecs()).thenReturn(List.of(spec("other", "demo")));
        AgentCapabilityChangeNotifier notifier = mock(AgentCapabilityChangeNotifier.class);

        new McpCatalogMemoryInvalidationListener(center, notifier)
                .onCatalogChanged(new McpCatalogChangedEvent("nutrition-mcp", false));

        verify(notifier, never()).notifyChanged(anyString());
        assertThat(center.listAgentSpecs()).hasSize(1);
    }

    private static AgentSpec spec(String agentId, String mcpServer) {
        return new AgentSpec(
                new AgentSpec.Identity(agentId, agentId, "test"),
                null,
                new AgentSpec.McpConfig(List.of(mcpServer)),
                null, null, null, null, null, null);
    }
}
