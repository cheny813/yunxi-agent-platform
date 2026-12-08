package io.yunxi.app.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.alibaba.nacos.api.NacosFactory;
import com.alibaba.nacos.api.config.ConfigService;
import io.yunxi.capability.McpDirectory;
import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

/**
 * MCP 目录强制 Nacos（消除双路径）：
 * [Nacos] 是唯一真相源；static-servers 仅作首次引导种子；连接/发布失败 fail-fast，无静默降级。
 */
class NacosMcpRegistrationSourceMandatoryTest {

    private McpNacosProperties props() {
        McpNacosProperties p = new McpNacosProperties();
        p.setServerAddr("127.0.0.1:8848");
        p.setDataId("yunxi.mcp-servers.json");
        p.setGroup("YUNXI_MCP_GROUP");
        return p;
    }

    @Test
    void init_emptyNacosSnapshot_seedsStaticServersAndPublishes() throws Exception {
        McpDirectory directory = mock(McpDirectory.class);
        McpNacosProperties props = props();
        McpServerConfig seed = new McpServerConfig();
        seed.setName("seed-mcp");
        seed.setTransport("sse");
        seed.setUrl("http://localhost:1/mcp/sse");
        seed.setEnabled(true);
        props.setStaticServers(List.of(seed));

        ConfigService cs = mock(ConfigService.class);
        when(cs.getConfig(anyString(), anyString(), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(null); // Nacos dataId 不存在（首次启动）
        try {
            when(cs.publishConfigCas(anyString(), anyString(), anyString(), anyString()))
                    .thenReturn(true); // CAS 成功
        } catch (com.alibaba.nacos.api.exception.NacosException e) {
            throw new IllegalStateException(e);
        }

        try (MockedStatic<NacosFactory> factory = mockStatic(NacosFactory.class)) {
            factory.when(() -> NacosFactory.createConfigService(any(Properties.class))).thenReturn(cs);
            NacosMcpRegistrationSource source = new NacosMcpRegistrationSource(directory, props);
            source.init();

            verify(directory).register(any());
            verify(cs).publishConfigCas(anyString(), anyString(), anyString(), anyString());
            assertThat(source.isNacosManaged()).isTrue();
        }
    }

    @Test
    void init_nacosUnreachable_failsFast() throws Exception {
        McpDirectory directory = mock(McpDirectory.class);
        ConfigService cs = mock(ConfigService.class);
        when(cs.getConfig(anyString(), anyString(), org.mockito.ArgumentMatchers.anyLong()))
                .thenThrow(new com.alibaba.nacos.api.exception.NacosException(500, "down"));

        try (MockedStatic<NacosFactory> factory = mockStatic(NacosFactory.class)) {
            factory.when(() -> NacosFactory.createConfigService(any(Properties.class))).thenReturn(cs);
            NacosMcpRegistrationSource source = new NacosMcpRegistrationSource(directory, props());

            assertThatThrownBy(source::init)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Nacos MCP 目录初始化失败");
        }
    }

    @Test
    void publishSnapshot_failure_throwsFailFast() throws Exception {
        McpDirectory directory = mock(McpDirectory.class);
        when(directory.all()).thenReturn(List.of());

        ConfigService cs = mock(ConfigService.class);
        when(cs.getConfig(anyString(), anyString(), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn("[]"); // 快照存在，非首次引导
        doThrowOnPublish(cs);

        try (MockedStatic<NacosFactory> factory = mockStatic(NacosFactory.class)) {
            factory.when(() -> NacosFactory.createConfigService(any(Properties.class))).thenReturn(cs);
            NacosMcpRegistrationSource source = new NacosMcpRegistrationSource(directory, props());
            source.init();

            McpServerConfig cfg = new McpServerConfig();
            cfg.setName("x-mcp");
            cfg.setEnabled(true);
            assertThatThrownBy(() -> source.register(cfg))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("发布 Nacos 快照失败");
        }
    }

    private static void doThrowOnPublish(ConfigService cs) throws Exception {
        org.mockito.Mockito.doThrow(
                        new com.alibaba.nacos.api.exception.NacosException(500, "publish failed"))
                .when(cs).publishConfig(anyString(), anyString(), anyString());
    }
}
