package io.yunxi.app.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.alibaba.nacos.api.NacosFactory;
import com.alibaba.nacos.api.config.ConfigService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.yunxi.capability.InMemoryMcpDirectory;
import io.yunxi.capability.McpDirectory;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

/** MCP 全量配置快照契约：Nacos 快照保留全部字段，运行时目录只投影启用项。 */
class NacosMcpRegistrationSourceSnapshotTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private McpNacosProperties props() {
        McpNacosProperties p = new McpNacosProperties();
        p.setServerAddr("127.0.0.1:8848");
        p.setDataId("yunxi.mcp-servers.json");
        p.setGroup("YUNXI_MCP_GROUP");
        return p;
    }

    private Fixture fixture(String snapshot) throws Exception {
        ConfigService cs = mock(ConfigService.class);
        when(cs.getConfig(anyString(), anyString(), anyLong())).thenReturn(snapshot);
        MockedStatic<NacosFactory> factory = mockStatic(NacosFactory.class);
        factory.when(() -> NacosFactory.createConfigService(any(Properties.class))).thenReturn(cs);
        McpDirectory directory = new InMemoryMcpDirectory();
        NacosMcpRegistrationSource source = new NacosMcpRegistrationSource(directory, props());
        source.init();
        return new Fixture(source, directory, cs, factory);
    }

    private static McpServerConfig config(String name, boolean enabled) {
        McpServerConfig cfg = new McpServerConfig();
        cfg.setName(name);
        cfg.setTransport("sse");
        cfg.setUrl("http://localhost:1/mcp/sse");
        cfg.setCommand(null);
        cfg.setHeaders(Map.of("Authorization", "Bearer secret-token"));
        cfg.setEnv(Map.of("API_KEY", "supersecretvalue"));
        cfg.setTimeout(7);
        cfg.setEnabled(enabled);
        cfg.setDescription("desc-" + name);
        cfg.setGroup("group-" + name);
        cfg.setToolNamePrefix("mem_");
        return cfg;
    }

    @Test
    void register_preservesAdminFieldsInReadBackAndSnapshot() throws Exception {
        try (Fixture f = fixture("[]")) {
            McpServerConfig cfg = config("demo", true);

            f.source().register(cfg);

            assertThat(f.source().currentEntries()).singleElement().satisfies(actual -> {
                assertThat(actual.getEnabled()).isTrue();
                assertThat(actual.getDescription()).isEqualTo("desc-demo");
                assertThat(actual.getGroup()).isEqualTo("group-demo");
                assertThat(actual.getToolNamePrefix()).isEqualTo("mem_");
                assertThat(actual.getTimeout()).isEqualTo(7);
                assertThat(actual.getHeaders()).containsEntry("Authorization", "Bearer secret-token");
                assertThat(actual.getEnv()).containsEntry("API_KEY", "supersecretvalue");
            });
            ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
            verify(f.configService(), atLeastOnce()).publishConfig(anyString(), anyString(), content.capture());
            assertThat(content.getValue()).contains("\"description\":\"desc-demo\"")
                    .contains("\"group\":\"group-demo\"").contains("\"timeout\":7")
                    .contains("\"toolNamePrefix\":\"mem_\"");
        }
    }

    @Test
    void register_disabledServerIsKeptInSnapshotButNotProjectedIntoDirectory() throws Exception {
        try (Fixture f = fixture("[]")) {
            f.source().register(config("demo", false));

            assertThat(f.source().currentEntries()).singleElement()
                    .extracting(McpServerConfig::getEnabled).isEqualTo(false);
            assertThat(f.directory().all()).isEmpty();
            ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
            verify(f.configService(), atLeastOnce()).publishConfig(anyString(), anyString(), content.capture());
            assertThat(content.getValue()).contains("\"enabled\":false").contains("\"description\":\"desc-demo\"");
        }
    }

    @Test
    void syncFromContent_disabledEntryRetainsFullConfigWithoutDirectoryProjection() throws Exception {
        String snapshot = MAPPER.writeValueAsString(List.of(config("demo", false)));
        try (Fixture f = fixture(snapshot)) {
            assertThat(f.source().currentEntries()).singleElement().satisfies(actual -> {
                assertThat(actual.getEnabled()).isFalse();
                assertThat(actual.getDescription()).isEqualTo("desc-demo");
                assertThat(actual.getHeaders()).containsEntry("Authorization", "Bearer secret-token");
            });
            assertThat(f.directory().all()).isEmpty();
        }
    }

    private record Fixture(NacosMcpRegistrationSource source, McpDirectory directory,
                           ConfigService configService, MockedStatic<NacosFactory> factory)
            implements AutoCloseable {
        @Override
        public void close() {
            factory.close();
        }
    }
}
