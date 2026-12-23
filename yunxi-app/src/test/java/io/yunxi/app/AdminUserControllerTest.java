package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yunxi.app.admin.AdminUserController;
import io.yunxi.config.InMemoryConfigCenter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 用户管理端点契约：列表不泄露口令哈希、创建成功落库、重名 409、非法输入 400。 */
class AdminUserControllerTest {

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
        AdminAccountWriteGuard guard = org.mockito.Mockito.mock(AdminAccountWriteGuard.class);
        AdminIdentityResolver resolver = org.mockito.Mockito.mock(AdminIdentityResolver.class);
        org.mockito.Mockito.when(resolver.current()).thenReturn(
                io.yunxi.definition.AdminCredential.fullAccess("admin", ""));
        // standalone MockMvc 默认无 Jackson 转换器，须显式装配，@RequestBody 与响应体才能按 JSON 编解码。
        mockMvc = MockMvcBuilders.standaloneSetup(new AdminUserController(service,
                        org.mockito.Mockito.mock(org.springframework.beans.factory.ObjectProvider.class),
                        guard, resolver))
                .setMessageConverters(new org.springframework.http.converter.json.MappingJackson2HttpMessageConverter())
                .build();
    }

    @Test
    void listReturnsSeededUserWithoutHash() throws Exception {
        mockMvc.perform(get("/v1/admin/users"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.users.length()").value(1))
                .andExpect(jsonPath("$.users[0].username").value("admin"))
                .andExpect(jsonPath("$.users[0].updatedAt").exists())
                .andExpect(jsonPath("$.users[0].menuPermissions").exists())
                .andExpect(jsonPath("$.users[0].tenantScope").value("ALL"))
                .andExpect(jsonPath("$.users[0].passwordHash").doesNotExist());
    }

    @Test
    void createReturnsOkAndStoresHashedCredential() throws Exception {
        mockMvc.perform(post("/v1/admin/users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"ops-user\",\"password\":\"ops-pass-123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(true));

        assertTrue(configCenter.getAdminCredential("ops-user").orElseThrow().passwordHash().startsWith("$2"),
                "创建的用户口令必须以 BCrypt 哈希落库");
    }

    @Test
    void createDuplicateReturnsConflict() throws Exception {
        mockMvc.perform(post("/v1/admin/users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"other-pass-1\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").exists());
    }

    @Test
    void createInvalidInputReturnsBadRequest() throws Exception {
        mockMvc.perform(post("/v1/admin/users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"bad name!\",\"password\":\"ops-pass-123\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").exists());

        mockMvc.perform(post("/v1/admin/users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"ops-user\",\"password\":\"short\"}"))
                .andExpect(status().isBadRequest());
    }
}
