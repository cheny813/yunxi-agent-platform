package io.yunxi.app.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.spring.boot.admin.registry.AgentRegistry;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** 工具目录端点：聚合运行中 Agent 的真实工具名与展示名，作为自定义 Agent 表单多选控件的数据源。 */
class ToolCatalogAdminControllerTest {

    @SuppressWarnings("unchecked")
    private static ObjectProvider<AgentRegistry> providerOf(AgentRegistry registry) {
        ObjectProvider<AgentRegistry> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(registry);
        return provider;
    }

    private static AgentTool tool(String name, String title) {
        AgentTool tool = mock(AgentTool.class);
        when(tool.getName()).thenReturn(name);
        when(tool.getTitle()).thenReturn(title);
        return tool;
    }

    private static Agent agentWithTools(AgentTool... tools) {
        Agent agent = mock(Agent.class);
        Toolkit toolkit = mock(Toolkit.class);
        Set<String> names = Set.of(java.util.Arrays.stream(tools).map(AgentTool::getName).toArray(String[]::new));
        when(toolkit.getToolNames()).thenReturn(names);
        for (AgentTool tool : tools) {
            when(toolkit.getTool(tool.getName())).thenReturn(tool);
        }
        when(agent.getToolkit()).thenReturn(toolkit);
        return agent;
    }

    @Test
    void unionsToolNamesAcrossProvisionedAgentsSortedAndCarriesTitles() {
        AgentRegistry registry = mock(AgentRegistry.class);
        List<Agent> agents = List.of(
                agentWithTools(tool("read_file", null), tool("rag_retrieve", "知识库检索")),
                agentWithTools(tool("execute", "执行命令")));
        when(registry.list()).thenReturn(agents);
        ToolCatalogAdminController controller = new ToolCatalogAdminController(providerOf(registry));
        ToolCatalogAdminController.ToolCatalogView view = controller.get();
        assertThat(view.tools()).extracting(ToolCatalogAdminController.ToolInfo::name)
                .containsExactly("execute", "rag_retrieve", "read_file");
        assertThat(view.tools()).extracting(ToolCatalogAdminController.ToolInfo::title)
                .containsExactly("执行命令", "知识库检索", null);
        assertThat(view.agentCount()).isEqualTo(2);
    }

    @Test
    void titleOfFirstAgentSupplyingOneWinsOverNulls() {
        AgentRegistry registry = mock(AgentRegistry.class);
        List<Agent> agents = List.of(
                agentWithTools(tool("rag_retrieve", null)),
                agentWithTools(tool("rag_retrieve", "知识库检索")));
        when(registry.list()).thenReturn(agents);
        ToolCatalogAdminController controller = new ToolCatalogAdminController(providerOf(registry));
        ToolCatalogAdminController.ToolCatalogView view = controller.get();
        assertThat(view.tools()).hasSize(1);
        assertThat(view.tools().get(0).title()).isEqualTo("知识库检索");
    }

    @Test
    void skipsAgentsWithoutToolkitButStillCountsScannedAgents() {
        AgentRegistry registry = mock(AgentRegistry.class);
        Agent agentWithoutToolkit = mock(Agent.class);
        when(agentWithoutToolkit.getToolkit()).thenReturn(null);
        List<Agent> agents = List.of(agentWithoutToolkit, agentWithTools(tool("memory_search", null)));
        when(registry.list()).thenReturn(agents);
        ToolCatalogAdminController controller = new ToolCatalogAdminController(providerOf(registry));
        ToolCatalogAdminController.ToolCatalogView view = controller.get();
        assertThat(view.tools()).hasSize(1);
        assertThat(view.tools().get(0).name()).isEqualTo("memory_search");
        assertThat(view.agentCount()).isEqualTo(2);
    }

    @Test
    void returnsEmptyCatalogWhenRegistryUnavailable() {
        @SuppressWarnings("unchecked")
        ObjectProvider<AgentRegistry> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        ToolCatalogAdminController controller = new ToolCatalogAdminController(provider);
        ToolCatalogAdminController.ToolCatalogView view = controller.get();
        assertThat(view.tools()).isEmpty();
        assertThat(view.agentCount()).isEqualTo(0);
    }
}
