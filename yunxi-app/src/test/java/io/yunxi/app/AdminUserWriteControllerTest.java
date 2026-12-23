package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yunxi.app.admin.AdminUserController;
import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.definition.AdminAccountStatus;
import io.yunxi.definition.AdminTenantScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 用户管理写端点契约：删除/停用/授权成功语义与防自锁 400。 */
class AdminUserWriteControllerTest {

    private InMemoryConfigCenter configCenter;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        configCenter = new InMemoryConfigCenter();
        SecurityProperties properties = new SecurityProperties();
        properties.setUserPassword("current-pass-1");
        AdminAccountService service = new AdminAccountService(configCenter, properties,
                new BCryptPasswordEncoder());
        service.ensureSeeded();
        service.createUser("ops-user", "ops-pass-123");
        AdminAccountWriteGuard guard = org.mockito.Mockito.mock(AdminAccountWriteGuard.class);
        AdminIdentityResolver resolver = org.mockito.Mockito.mock(AdminIdentityResolver.class);
        org.mockito.Mockito.when(resolver.current())
                .thenReturn(io.yunxi.definition.AdminCredential.fullAccess("admin", ""));
        mockMvc = MockMvcBuilders.standaloneSetup(new AdminUserController(service,
                        org.mockito.Mockito.mock(org.springframework.beans.factory.ObjectProvider.class),
                        guard, resolver))
                .setMessageConverters(new org.springframework.http.converter.json.MappingJackson2HttpMessageConverter())
                .build();
    }

    @Test
    void disableReturnsOkAndRejectsLastFullAdmin() throws Exception {
        mockMvc.perform(post("/v1/admin/users/ops-user/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DISABLED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true));
        assertEquals(AdminAccountStatus.DISABLED,
                configCenter.getAdminCredential("ops-user").orElseThrow().status());

        mockMvc.perform(post("/v1/admin/users/admin/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DISABLED\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void deleteReturnsOkAndRejectsLastFullAdmin() throws Exception {
        mockMvc.perform(delete("/v1/admin/users/ops-user"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deleted").value(true));
        assertEquals(true, configCenter.getAdminCredential("ops-user").isEmpty());

        mockMvc.perform(delete("/v1/admin/users/admin"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void grantReturnsOkAndRejectsInvalidInput() throws Exception {
        mockMvc.perform(put("/v1/admin/users/ops-user/grant")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"menuPermissions\":[\"/tenants\",\"/quota\"],"
                                + "\"tenantScope\":\"LIST\",\"allowedTenantIds\":[\"t1\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.granted").value(true));
        assertEquals(AdminTenantScope.LIST,
                configCenter.getAdminCredential("ops-user").orElseThrow().tenantScope());

        mockMvc.perform(put("/v1/admin/users/ops-user/grant")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"menuPermissions\":[\"/bad-menu\"],"
                                + "\"tenantScope\":\"ALL\",\"allowedTenantIds\":[]}"))
                .andExpect(status().isBadRequest());
    }
}
