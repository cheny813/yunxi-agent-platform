package io.yunxi.app;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yunxi.app.admin.CapabilityFragmentAdminController;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.CapabilityFragment;
import io.yunxi.definition.Tenant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 能力片段管理端契约：注册写入配置中心、租户校验与按租户列表回读。 */
class CapabilityFragmentAdminControllerTest {

    private ConfigCenter configCenter;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        configCenter = mock(ConfigCenter.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new CapabilityFragmentAdminController(
                        configCenter, mock(io.yunxi.observability.AdminAuditSink.class)))
                .setMessageConverters(new MappingJackson2HttpMessageConverter())
                .build();
    }

    @Test
    void registerPersistsCapabilityFragment() throws Exception {
        when(configCenter.getTenant("t1")).thenReturn(Optional.of(Tenant.active("t1", "租户一")));

        mockMvc.perform(put("/v1/admin/capability-fragments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"t1","fragmentId":"extra-tools","version":1,
                                 "kind":"PERMISSION",
                                 "permission":{"allowedTools":["tool1","tool3"]}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value("t1"))
                .andExpect(jsonPath("$.fragmentId").value("extra-tools"))
                .andExpect(jsonPath("$.version").value(1));

        verify(configCenter).registerCapabilityFragment(any(CapabilityFragment.class));
    }

    @Test
    void registerRejectsUnknownTenantWithoutWriting() throws Exception {
        when(configCenter.getTenant("ghost")).thenReturn(Optional.empty());

        mockMvc.perform(put("/v1/admin/capability-fragments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"ghost","fragmentId":"extra-tools","version":1,
                                 "kind":"PERMISSION",
                                 "permission":{"allowedTools":["tool1"]}}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("tenant_not_registered"));

        verify(configCenter, never()).registerCapabilityFragment(any());
    }

    @Test
    void listReturnsTenantScopedFragments() throws Exception {
        when(configCenter.listCapabilityFragments("t1")).thenReturn(List.of(
                CapabilityFragment.permission("t1", "extra-tools", 1,
                        new AgentSpec.PermissionConfig(null, null, List.of("tool3"), null))));

        mockMvc.perform(get("/v1/admin/capability-fragments").param("tenantId", "t1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].fragmentId").value("extra-tools"))
                .andExpect(jsonPath("$[0].kind").value("PERMISSION"));
    }
}
