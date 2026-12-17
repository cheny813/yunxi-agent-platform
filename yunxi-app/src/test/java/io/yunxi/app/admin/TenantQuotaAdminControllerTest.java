package io.yunxi.app.admin;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.OrgQuotaConfig;
import io.yunxi.definition.TenantQuotaConfig;
import io.yunxi.definition.UserQuotaConfig;
import io.yunxi.observability.AdminAuditSink;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 配额管理端契约：租户/用户两级配额覆盖的读写经 ConfigCenter 单一真相源，
 * 变更落管理审计（operator=admin）；未设置读取返回 404；非法请求体 400。
 */
class TenantQuotaAdminControllerTest {

    private ConfigCenter configCenter;
    private AdminAuditSink adminAuditSink;
    private MockMvc mockMvc;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        configCenter = mock(ConfigCenter.class);
        adminAuditSink = mock(AdminAuditSink.class);
        ObjectProvider<AdminAuditSink> auditProvider = mock(ObjectProvider.class);
        when(auditProvider.getIfAvailable()).thenReturn(adminAuditSink);
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new TenantQuotaAdminController(configCenter, auditProvider))
                .setMessageConverters(new MappingJackson2HttpMessageConverter())
                .build();
    }

    @Test
    void putTenantQuota_registersConfigAndEmitsAudit() throws Exception {
        mockMvc.perform(put("/v1/admin/quota/tenants/t1")
                        .contentType("application/json")
                        .content("""
                                {"dailyRequestLimit": 1000, "dailyTokenLimit": 500000}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value("t1"))
                .andExpect(jsonPath("$.dailyRequestLimit").value(1000))
                .andExpect(jsonPath("$.dailyTokenLimit").value(500000));

        ArgumentCaptor<TenantQuotaConfig> captor = ArgumentCaptor.forClass(TenantQuotaConfig.class);
        verify(configCenter).registerTenantQuotaConfig(captor.capture());
        assertThat(captor.getValue().tenantId()).isEqualTo("t1");
        assertThat(captor.getValue().dailyRequestLimit()).isEqualTo(1000L);
        assertThat(captor.getValue().dailyTokenLimit()).isEqualTo(500000L);
        verify(adminAuditSink).emit(any());
    }

    @Test
    void putTenantQuota_allNullFields_rejected() throws Exception {
        mockMvc.perform(put("/v1/admin/quota/tenants/t1")
                        .contentType("application/json")
                        .content("{}"))
                .andExpect(status().isBadRequest());
        verify(configCenter, never()).registerTenantQuotaConfig(any());
    }

    @Test
    void getTenantQuota_existing_returnsConfig() throws Exception {
        when(configCenter.getTenantQuotaConfig("t1"))
                .thenReturn(Optional.of(new TenantQuotaConfig("t1", 10L, null, null, 200L, null, null)));
        mockMvc.perform(get("/v1/admin/quota/tenants/t1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value("t1"))
                .andExpect(jsonPath("$.dailyTokenLimit").value(200));
    }

    @Test
    void getTenantQuota_missing_returns404() throws Exception {
        when(configCenter.getTenantQuotaConfig("nope")).thenReturn(Optional.empty());
        mockMvc.perform(get("/v1/admin/quota/tenants/nope"))
                .andExpect(status().isNotFound());
    }

    @Test
    void listTenantQuotas_returnsAll() throws Exception {
        when(configCenter.listTenantQuotaConfigs()).thenReturn(List.of(
                new TenantQuotaConfig("t1", 10L, null, null, null, null, null),
                new TenantQuotaConfig("t2", null, null, null, 500L, null, null)));
        mockMvc.perform(get("/v1/admin/quota/tenants"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void deleteTenantQuota_removesAndEmitsAudit() throws Exception {
        mockMvc.perform(delete("/v1/admin/quota/tenants/t1"))
                .andExpect(status().isOk());
        verify(configCenter).removeTenantQuotaConfig("t1");
        verify(adminAuditSink).emit(any());
    }

    @Test
    void putUserQuota_registersConfigAndEmitsAudit() throws Exception {
        mockMvc.perform(put("/v1/admin/quota/tenants/t1/users/u1")
                        .contentType("application/json")
                        .content("""
                                {"dailyTokenLimit": 50000}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value("t1"))
                .andExpect(jsonPath("$.userId").value("u1"))
                .andExpect(jsonPath("$.dailyTokenLimit").value(50000));

        ArgumentCaptor<UserQuotaConfig> captor = ArgumentCaptor.forClass(UserQuotaConfig.class);
        verify(configCenter).registerUserQuotaConfig(captor.capture());
        assertThat(captor.getValue().itemId()).isEqualTo("t1:u1");
        verify(adminAuditSink).emit(any());
    }

    @Test
    void putUserQuota_missingTokenLimit_rejected() throws Exception {
        mockMvc.perform(put("/v1/admin/quota/tenants/t1/users/u1")
                        .contentType("application/json")
                        .content("{}"))
                .andExpect(status().isBadRequest());
        verify(configCenter, never()).registerUserQuotaConfig(any());
    }

    @Test
    void listUserQuotasByTenant_filtersTenant() throws Exception {
        when(configCenter.listUserQuotaConfigs("t1")).thenReturn(List.of(
                new UserQuotaConfig("t1", "u1", 100L, null)));
        mockMvc.perform(get("/v1/admin/quota/tenants/t1/users"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].userId").value("u1"));
    }

    @Test
    void deleteUserQuota_removesAndEmitsAudit() throws Exception {
        mockMvc.perform(delete("/v1/admin/quota/tenants/t1/users/u1"))
                .andExpect(status().isOk());
        verify(configCenter).removeUserQuotaConfig("t1", "u1");
        verify(adminAuditSink).emit(any());
    }

    @Test
    void putOrgQuota_registersAggregateConfigAndEmitsAudit() throws Exception {
        mockMvc.perform(put("/v1/admin/quota/tenants/t1/orgs/org-1")
                        .contentType("application/json")
                        .content("""
                                {"dailyRequestLimit": 500, "dailyTokenLimit": 100000}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value("t1"))
                .andExpect(jsonPath("$.orgId").value("org-1"))
                .andExpect(jsonPath("$.dailyTokenLimit").value(100000));

        ArgumentCaptor<OrgQuotaConfig> captor = ArgumentCaptor.forClass(OrgQuotaConfig.class);
        verify(configCenter).registerOrgQuotaConfig(captor.capture());
        assertThat(captor.getValue().orgId()).isEqualTo("org-1");
        assertThat(captor.getValue().dailyRequestLimit()).isEqualTo(500L);
        verify(adminAuditSink).emit(any());
    }

    @Test
    void putOrgQuota_allNullFields_rejected() throws Exception {
        mockMvc.perform(put("/v1/admin/quota/tenants/t1/orgs/org-1")
                        .contentType("application/json")
                        .content("{}"))
                .andExpect(status().isBadRequest());
        verify(configCenter, never()).registerOrgQuotaConfig(any());
    }

    @Test
    void getOrgQuota_existing_returnsConfig() throws Exception {
        when(configCenter.getOrgQuotaConfig("t1", "org-1"))
                .thenReturn(Optional.of(new OrgQuotaConfig("t1", "org-1", 10L, 200L, null)));
        mockMvc.perform(get("/v1/admin/quota/tenants/t1/orgs/org-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orgId").value("org-1"))
                .andExpect(jsonPath("$.dailyTokenLimit").value(200));
    }

    @Test
    void deleteOrgQuota_removesAndEmitsAudit() throws Exception {
        mockMvc.perform(delete("/v1/admin/quota/tenants/t1/orgs/org-1"))
                .andExpect(status().isOk());
        verify(configCenter).removeOrgQuotaConfig("t1", "org-1");
        verify(adminAuditSink).emit(any());
    }
}
