package io.yunxi.app;

import io.yunxi.app.admin.ApplicationLifecycleAdminController;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.ApplicationStatus;
import io.yunxi.definition.RegisteredApplication;
import io.yunxi.definition.Tenant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 应用生命周期管理端点契约测试：注册 / 停用 / 查询的 HTTP 语义与 ConfigCenter 写入联动。 */
class ApplicationLifecycleAdminControllerTest {

    private ConfigCenter configCenter;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        configCenter = mock(ConfigCenter.class);
        ApplicationLifecycleAdminController controller =
                new ApplicationLifecycleAdminController(configCenter, mock(io.yunxi.observability.AdminAuditSink.class));
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new TenantLifecycleExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter())
                .build();
    }

    @Test
    void registerCreatesActiveApplication() throws Exception {
        when(configCenter.getTenant("t1")).thenReturn(Optional.of(Tenant.active("t1", "t1")));

        mockMvc.perform(put("/v1/admin/applications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"appId":"app-1","tenantId":"t1","displayName":"订单应用"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.appId").value("app-1"))
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        verify(configCenter).registerApplication(any(RegisteredApplication.class));
    }

    @Test
    void registerRejectsUnknownTenantWithoutWritingApplication() throws Exception {
        when(configCenter.getTenant("ghost")).thenReturn(Optional.empty());

        mockMvc.perform(put("/v1/admin/applications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"appId":"app-ghost","tenantId":"ghost","displayName":"悬空应用"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("tenant_not_registered"));

        verify(configCenter, never()).registerApplication(any());
    }

    @Test
    void suspendRejectsNextRequestViaAdmit() throws Exception {
        RegisteredApplication active = RegisteredApplication.active("app-1", "t1");
        when(configCenter.getApplication("app-1")).thenReturn(Optional.of(active));
        when(configCenter.listApplications()).thenReturn(List.of(active));

        mockMvc.perform(patch("/v1/admin/applications/app-1/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"SUSPENDED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUSPENDED"));

        verify(configCenter).registerApplication(any(RegisteredApplication.class));
    }

    @Test
    void listApplications() throws Exception {
        when(configCenter.listApplications())
                .thenReturn(List.of(RegisteredApplication.active("app-1", "t1")));

        mockMvc.perform(get("/v1/admin/applications"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].appId").value("app-1"));
    }

    @Test
    void invalidStatusReturnsBadRequest() throws Exception {
        when(configCenter.listApplications()).thenReturn(List.of());

        mockMvc.perform(patch("/v1/admin/applications/app-1/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"BOGUS\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void suspendUnknownApplicationReturnsNotFound() throws Exception {
        when(configCenter.getApplication("ghost")).thenReturn(Optional.empty());

        mockMvc.perform(patch("/v1/admin/applications/ghost/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"SUSPENDED\"}"))
                .andExpect(status().isNotFound());
    }
}
