package io.yunxi.app;

import io.yunxi.app.admin.TenantLifecycleAdminController;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.Tenant;
import io.yunxi.definition.TenantStatus;
import io.yunxi.runtime.tenant.TenantLifecycleService;
import io.yunxi.observability.AdminAuditSink;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 租户生命周期管理端点契约测试：停用/退役经服务层写入并即时生效。 */
class TenantLifecycleAdminControllerTest {

    private ConfigCenter configCenter;
    private TenantLifecycleService lifecycle;
    private AdminAuditSink auditSink;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        configCenter = mock(ConfigCenter.class);
        lifecycle = mock(TenantLifecycleService.class);
        auditSink = mock(AdminAuditSink.class);
        when(configCenter.getTenant("t1")).thenReturn(Optional.of(Tenant.active("t1", "t1")));
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new TenantLifecycleAdminController(lifecycle, configCenter, auditSink))
                .setControllerAdvice(new TenantLifecycleExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter())
                .build();
    }

    @Test
    void suspendTenant() throws Exception {
        mockMvc.perform(patch("/v1/admin/tenants/t1/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"SUSPENDED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value("t1"))
                .andExpect(jsonPath("$.status").value("SUSPENDED"));
        verify(lifecycle).markSuspended("t1");
    }

    @Test
    void archiveTenant() throws Exception {
        mockMvc.perform(patch("/v1/admin/tenants/t1/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ARCHIVED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ARCHIVED"));
        verify(lifecycle).markArchived("t1");
    }

    @Test
    void invalidStatusReturnsBadRequest() throws Exception {
        mockMvc.perform(patch("/v1/admin/tenants/t1/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"BOGUS\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void registerTenant_createsActiveTenant() throws Exception {
        when(configCenter.getTenant("t2")).thenReturn(Optional.empty());

        mockMvc.perform(post("/v1/admin/tenants")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tenantId\":\"t2\",\"displayName\":\"Tenant Two\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value("t2"))
                .andExpect(jsonPath("$.displayName").value("Tenant Two"))
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        verify(lifecycle).register(argThat(t -> t.tenantId().equals("t2")
                && t.displayName().equals("Tenant Two")
                && t.status() == TenantStatus.ACTIVE));
        verify(auditSink).emit(any());
    }

    @Test
    void registerTenant_duplicateReturnsConflictWithoutOverwrite() throws Exception {
        when(configCenter.getTenant("t1")).thenReturn(Optional.of(
                Tenant.active("t1", "Existing").withStatus(TenantStatus.SUSPENDED)));

        mockMvc.perform(post("/v1/admin/tenants")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tenantId\":\"t1\",\"displayName\":\"Other\"}"))
                .andExpect(status().isConflict());

        verify(lifecycle, never()).register(any());
    }

    @Test
    void registerTenant_blankTenantIdReturnsBadRequest() throws Exception {
        mockMvc.perform(post("/v1/admin/tenants")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tenantId\":\"  \",\"displayName\":\"Blank\"}"))
                .andExpect(status().isBadRequest());

        verify(lifecycle, never()).register(any());
    }

    @Test
    void restoreTenant() throws Exception {
        mockMvc.perform(patch("/v1/admin/tenants/t1/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value("t1"))
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        verify(lifecycle).restore("t1");
        verify(auditSink).emit(any());
    }
}
