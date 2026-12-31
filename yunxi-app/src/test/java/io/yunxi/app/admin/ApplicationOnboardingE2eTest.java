package io.yunxi.app.admin;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.yunxi.config.ConfigCenter;
import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.definition.Tenant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** 自助接入全链路端到端契约：申请 → 审批 → 领证 → 数据面放行 → 管理面拒绝。 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(ApplicationOnboardingE2eTest.StubConfig.class)
class ApplicationOnboardingE2eTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private MockMvc mockMvc;

    @TestConfiguration
    static class StubConfig {
        /** 内存真相源同时实现 ConfigCenter 与 ApplicationOnboardingStore，供完整上下文接线。 */
        @Bean
        @Primary
        ConfigCenter stubConfigCenter() {
            InMemoryConfigCenter center = new InMemoryConfigCenter();
            center.registerTenant(Tenant.active("tenant-a", "租户 A"));
            return center;
        }
    }

    @DynamicPropertySource
    static void securityProperties(DynamicPropertyRegistry registry) {
        registry.add("yunxi.security.user-name", () -> "admin");
        registry.add("yunxi.security.user-password", () -> "test-secret");
        registry.add("yunxi.security.reset-admin-credential", () -> "true");
    }

    @Test
    void fullOnboardingFlowEndToEnd() throws Exception {
        mockMvc.perform(get("/actuator/health")).andExpect(status().isOk());

        String submitBody = mockMvc.perform(post("/v1/public/application-requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"appId\":\"partner-e2e\",\"displayName\":\"E2E 接入\","
                                + "\"contact\":\"ops@example.com\",\"purpose\":\"对话集成\"}"))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        String requestId = JSON.readTree(submitBody).get("requestId").asText();

        mockMvc.perform(post("/v1/public/application-requests/" + requestId + "/claim")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"claimToken\":\"invalid\"}"))
                .andExpect(status().isUnauthorized());

        String approveBody = mockMvc.perform(post("/v1/admin/application-requests/" + requestId + "/approve")
                        .with(httpBasic("admin", "test-secret"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tenantId\":\"tenant-a\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String claimToken = JSON.readTree(approveBody).get("claimToken").asText();

        String claimBody = mockMvc.perform(post("/v1/public/application-requests/" + requestId + "/claim")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"claimToken\":\"" + claimToken + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String keyId = JSON.readTree(claimBody).get("keyId").asText();
        String secret = JSON.readTree(claimBody).get("secret").asText();

        mockMvc.perform(get("/api/mcp/servers")
                        .header("X-Yunxi-App-Id", "partner-e2e")
                        .header("X-Yunxi-Key-Id", keyId)
                        .header("X-Yunxi-Secret", secret))
                .andExpect(status().isOk());

        mockMvc.perform(get("/v1/admin/applications")
                        .header("X-Yunxi-App-Id", "partner-e2e")
                        .header("X-Yunxi-Key-Id", keyId)
                        .header("X-Yunxi-Secret", secret))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/v1/public/application-requests/" + requestId + "/claim")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"claimToken\":\"" + claimToken + "\"}"))
                .andExpect(status().isConflict());
    }
}
