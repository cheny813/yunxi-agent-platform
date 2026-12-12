package io.yunxi.app;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.agentscope.durable.DurableRuntime;
import io.agentscope.durable.DurableTypes.SessionPage;
import io.agentscope.durable.SessionBackend;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * {@code /v1/admin/durable/**} HTTP 级验证：认证（未认证 401）与端到端请求映射。
 * RBAC 由 SecurityConfig 的 {@code /v1/admin/**} hasRole(PLATFORM_ADMIN) 全局规则覆盖，
 * 租户隔离与异常映射语义由 {@link DurableAdminControllerTest} 确定性覆盖。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "yunxi.security.user-name=admin",
        "yunxi.security.user-password=test-secret",
        "yunxi.security.reset-admin-credential=true"
})
class DurableAdminControllerE2eTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private DurableRuntime durableRuntime;

    @MockitoBean
    private SessionBackend sessionBackend;

    @BeforeEach
    void stubRuntime() {
        when(durableRuntime.backend()).thenReturn(sessionBackend);
        when(sessionBackend.listSessions(eq("tenant-a"), any(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(new SessionPage(List.of(), null));
    }

    @Test
    void durableAdminRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/v1/admin/durable").param("tenantId", "tenant-a"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void pendingInteractionsRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/v1/admin/durable/pending-interactions")
                        .param("tenantId", "tenant-a"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void respondRequiresAuthentication() throws Exception {
        mockMvc.perform(post("/v1/admin/durable/chat-1/threads/main/turns/turn-1"
                        + "/interactions/i-1/respond")
                        .param("tenantId", "tenant-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\"resp-1\",\"approved\":true}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void pendingInteractionsIsReachableWhenAuthenticated() throws Exception {
        mockMvc.perform(get("/v1/admin/durable/pending-interactions")
                        .param("tenantId", "tenant-a")
                        .with(SecurityMockMvcRequestPostProcessors.httpBasic("admin", "test-secret")))
                .andExpect(status().isOk());
    }

    @Test
    void sessionsAreReachableWhenAuthenticated() throws Exception {
        mockMvc.perform(get("/v1/admin/durable")
                        .param("tenantId", "tenant-a")
                        .with(SecurityMockMvcRequestPostProcessors.httpBasic("admin", "test-secret")))
                .andExpect(status().isOk());
    }

    @Test
    void missingTenantIdIsRejected() throws Exception {
        mockMvc.perform(get("/v1/admin/durable")
                        .with(SecurityMockMvcRequestPostProcessors.httpBasic("admin", "test-secret")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void reconciliationIsAcceptedForAuthenticatedAdmin() throws Exception {
        String body = """
                {"requestId":"rec-1","evidenceRef":"audit://verified",
                 "outcomes":[{"callId":"call-1","toolName":"job","state":"SUCCESS","text":"ok"}]}
                """;
        mockMvc.perform(post("/v1/admin/durable/chat-1/threads/main/turns/turn-1/reconciliation")
                        .param("tenantId", "tenant-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .with(SecurityMockMvcRequestPostProcessors.httpBasic("admin", "test-secret")))
                .andExpect(status().isAccepted());
        Mockito.verify(sessionBackend).signal(any(), eq("turn-1"), any());
    }
}
