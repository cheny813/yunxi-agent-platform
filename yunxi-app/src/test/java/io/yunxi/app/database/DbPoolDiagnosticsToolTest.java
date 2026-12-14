package io.yunxi.app.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.tool.ToolkitConfig;
import io.yunxi.definition.AgentSpec;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** 数据库诊断工具契约：只读输出池与数据库状态；贡献点把工具注册进 database 工具组。 */
class DbPoolDiagnosticsToolTest {

    @SuppressWarnings("unchecked")
    private static ObjectProvider<DbPoolStatsTool> providerOf(DbPoolStatsTool tool) {
        ObjectProvider<DbPoolStatsTool> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(tool);
        return provider;
    }

    @Test
    void poolStats_returnsJsonWithPoolRuntimeFields() {
        DatabasePoolManager manager = mock(DatabasePoolManager.class);
        when(manager.stats()).thenReturn(Map.of(
                "pools", List.of(Map.of(
                        "poolName", "yunxi-config-center-pool",
                        "maximumPoolSize", 4,
                        "threadsAwaitingConnection", 0)),
                "database", Map.of("maxConnections", 100)));
        DbPoolStatsTool tool = new DbPoolStatsTool(manager);

        String output = tool.poolStats();

        assertThat(output)
                .contains("yunxi-config-center-pool")
                .contains("\"maximumPoolSize\":4")
                .contains("\"maxConnections\":100");
    }

    @Test
    void contributeTools_registersReadOnlyToolIntoDatabaseGroup() {
        DatabasePoolManager manager = mock(DatabasePoolManager.class);
        DbPoolStatsTool tool = new DbPoolStatsTool(manager);
        DatabaseDiagnosticsContributor contributor =
                new DatabaseDiagnosticsContributor(providerOf(tool));
        Toolkit toolkit = new Toolkit(ToolkitConfig.builder().build());
        AgentSpec spec = new AgentSpec(
                new AgentSpec.Identity("diag-agent", "Diag", "diag"),
                null, null, null, null, null, new AgentSpec.SubagentsConfig(List.of()), null);

        contributor.contributeTools(spec, toolkit);

        assertThat(toolkit.getToolNames()).contains("db_pool_stats");
        assertThat(toolkit.getActiveGroups()).contains("database");
    }

    @Test
    void contributeTools_toolUnavailable_skipsRegistration() {
        DatabaseDiagnosticsContributor contributor =
                new DatabaseDiagnosticsContributor(providerOf(null));
        Toolkit toolkit = new Toolkit(ToolkitConfig.builder().build());
        AgentSpec spec = new AgentSpec(
                new AgentSpec.Identity("diag-agent", "Diag", "diag"),
                null, null, null, null, null, new AgentSpec.SubagentsConfig(List.of()), null);

        contributor.contributeTools(spec, toolkit);

        assertThat(toolkit.getToolNames()).doesNotContain("db_pool_stats");
    }
}
