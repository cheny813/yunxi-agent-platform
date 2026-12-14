package io.yunxi.app;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.RegisteredApplication;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 凭证认证接线端到端契约：Filter 必须在 Spring Security 链上真实生效——有效凭证头通过认证层、
 * 无效凭证头 401。业务端点本身可返回其它状态，关键是认证判定正确。
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(ApplicationCredentialHttpE2eTest.StubConfig.class)
class ApplicationCredentialHttpE2eTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ConfigCenter configCenter;

    @MockitoBean
    private ApplicationCredentialAuthenticator authenticator;

    @TestConfiguration
    static class StubConfig {
        @Bean
        @Primary
        ConfigCenter stubConfigCenter() {
            ConfigCenter center = mock(ConfigCenter.class);
            when(center.isSharedAcrossInstances()).thenReturn(true);
            when(center.listIdentityLinks()).thenReturn(List.of());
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
    void validCredentialHeader_passesAuthenticationLayer() throws Exception {
        when(authenticator.authenticate("app-e2e", "key-1", "secret")).thenReturn(true);
        when(configCenter.getApplicationDirect("app-e2e"))
                .thenReturn(Optional.of(RegisteredApplication.active("app-e2e", "tenant-e2e")));
        when(configCenter.getApplication("app-e2e"))
                .thenReturn(Optional.of(RegisteredApplication.active("app-e2e", "tenant-e2e")));

        mockMvc.perform(get("/api/mcp/servers")
                        .header("X-Yunxi-App-Id", "app-e2e")
                        .header("X-Yunxi-Key-Id", "key-1")
                        .header("X-Yunxi-Secret", "secret"))
                .andExpect(status().isOk());
    }

    @Test
    void validCredentialHeader_canListButCannotMutateMcpServers() throws Exception {
        when(authenticator.authenticate("app-e2e", "key-1", "secret")).thenReturn(true);
        when(configCenter.getApplicationDirect("app-e2e"))
                .thenReturn(Optional.of(RegisteredApplication.active("app-e2e", "tenant-e2e")));
        when(configCenter.getApplication("app-e2e"))
                .thenReturn(Optional.of(RegisteredApplication.active("app-e2e", "tenant-e2e")));

        mockMvc.perform(post("/api/mcp/servers?name=demo")
                        .header("X-Yunxi-App-Id", "app-e2e")
                        .header("X-Yunxi-Key-Id", "key-1")
                        .header("X-Yunxi-Secret", "secret")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"transport\":\"stdio\",\"command\":\"noop\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void invalidCredentialHeader_rejected401() throws Exception {
        when(authenticator.authenticate("app-e2e", "key-1", "wrong")).thenReturn(false);

        mockMvc.perform(get("/api/mcp/servers")
                        .header("X-Yunxi-App-Id", "app-e2e")
                        .header("X-Yunxi-Key-Id", "key-1")
                        .header("X-Yunxi-Secret", "wrong"))
                .andExpect(status().isUnauthorized());
    }
}
