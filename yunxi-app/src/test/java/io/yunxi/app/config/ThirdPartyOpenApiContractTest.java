package io.yunxi.app.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.yunxi.config.ConfigCenter;
import io.yunxi.config.InMemoryConfigCenter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** 第三方应用接口文档契约：分组覆盖全部第三方端点、排除管理面、带中文摘要与认证头。 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(ThirdPartyOpenApiContractTest.StubConfig.class)
class ThirdPartyOpenApiContractTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private MockMvc mockMvc;

    @TestConfiguration
    static class StubConfig {
        @Bean
        @Primary
        ConfigCenter stubConfigCenter() {
            return new InMemoryConfigCenter();
        }
    }

    @DynamicPropertySource
    static void securityProperties(DynamicPropertyRegistry registry) {
        registry.add("yunxi.security.user-name", () -> "admin");
        registry.add("yunxi.security.user-password", () -> "test-secret");
        registry.add("yunxi.security.reset-admin-credential", () -> "true");
    }

    @Test
    void thirdPartyGroupCoversAllThirdPartyEndpointsWithoutAdmin() throws Exception {
        String body = mockMvc.perform(get("/v3/api-docs/third-party"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode paths = JSON.readTree(body).path("paths");

        for (String path : new String[] {
                "/v1/public/application-requests",
                "/v1/public/application-requests/{requestId}/claim",
                "/api/conversations",
                "/api/conversations/stream",
                "/v1/chat/completions",
                "/a2a/{agentId}",
                "/a2a/{agentId}/.well-known/agent-card.json",
                "/agui/run",
                "/agui/run/{agentId}",
                "/api/mcp/servers"}) {
            assertThat(paths.has(path)).as("第三方分组必须包含路径 %s", path).isTrue();
        }
        assertThat(paths.has("/v1/admin/applications")).isFalse();
        assertThat(paths.path("/api/mcp/servers").has("post")).isFalse();
        assertThat(paths.path("/api/mcp/servers").has("delete")).isFalse();
    }

    @Test
    void operationsCarryChineseSummaryAndCredentialParameters() throws Exception {
        String body = mockMvc.perform(get("/v3/api-docs/third-party"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode paths = JSON.readTree(body).path("paths");

        for (String path : new String[] {
                "/v1/public/application-requests", "/v1/chat/completions", "/api/conversations"}) {
            JsonNode op = paths.path(path).path("post");
            assertThat(op.path("summary").asText()).as("路径 %s 缺少中文摘要", path).isNotBlank();
            assertThat(op.path("summary").asText()).matches(".*[\\u4e00-\\u9fa5].*");
        }
        assertThat(paths.path("/v1/chat/completions").path("post").path("summary").asText())
                .contains("同步", "流式");
        paths.fields().forEachRemaining(entry -> entry.getValue().fields().forEachRemaining(op -> {
            assertThat(op.getValue().path("summary").asText())
                    .as("路径 %s 的 %s 操作缺少中文摘要", entry.getKey(), op.getKey())
                    .matches(".*[\\u4e00-\\u9fa5].*");
        }));
        JsonNode chatParams = paths.path("/v1/chat/completions").path("post").path("parameters");
        assertThat(parameterNames(chatParams)).contains("X-Yunxi-App-Id", "X-Yunxi-Key-Id", "X-Yunxi-Secret");
        JsonNode submitParams = paths.path("/v1/public/application-requests").path("post").path("parameters");
        assertThat(parameterNames(submitParams)).doesNotContain("X-Yunxi-Secret");
    }

    private static java.util.List<String> parameterNames(JsonNode params) {
        java.util.List<String> names = new java.util.ArrayList<>();
        if (params.isArray()) {
            params.forEach(p -> names.add(p.path("name").asText()));
        }
        return names;
    }
}
