package io.yunxi.app.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.yunxi.capability.McpServerSpec;
import org.junit.jupiter.api.Test;

/** MCP 目录条目与能力规格之间的前缀字段投影契约。 */
class McpServerConfigTest {

    @Test
    void toSpecCarriesToolNamePrefix() {
        McpServerConfig config = new McpServerConfig();
        config.setName("memory");
        config.setTransport("sse");
        config.setUrl("http://localhost:40502/mcp/sse");
        config.setToolNamePrefix("mem_");

        McpServerSpec spec = config.toSpec();

        assertEquals("mem_", spec.toolNamePrefix());
    }

    @Test
    void fromSpecRestoresToolNamePrefix() {
        McpServerSpec spec = McpServerSpec.sse("memory", "http://localhost:40502/mcp/sse")
                .withToolNamePrefix("mem_");

        McpServerConfig config = McpServerConfig.fromSpec(spec);

        assertEquals("mem_", config.getToolNamePrefix());
    }
}
