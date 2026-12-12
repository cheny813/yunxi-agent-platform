package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yunxi.app.admin.AdminAccountController;
import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.definition.AdminCredential;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 修改口令端点契约：非法输入 400 带错误信息，成功 200 且凭证立即更新（旧口令失效）。 */
class AdminAccountControllerTest {

    private InMemoryConfigCenter configCenter;
    private MockMvc mockMvc;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    @BeforeEach
    void setUp() {
        configCenter = new InMemoryConfigCenter();
        SecurityProperties properties = new SecurityProperties();
        properties.setUserPassword("current-pass-1");
        AdminAccountService service = new AdminAccountService(configCenter, properties,
                new BCryptPasswordEncoder());
        service.ensureSeeded();
        // 管理审计在端点内为可选依赖，本测试关注口令语义：mock 提供方的 getIfAvailable 默认返回 null 即跳过审计。
        // standalone MockMvc 默认无 Jackson 转换器，须显式装配，@RequestBody 与 Map 响应才能按 JSON 编解码。
        mockMvc = MockMvcBuilders.standaloneSetup(new AdminAccountController(service,
                        org.mockito.Mockito.mock(org.springframework.beans.factory.ObjectProvider.class)))
                .setMessageConverters(new org.springframework.http.converter.json.MappingJackson2HttpMessageConverter())
                .build();
    }

    private static String body(String current, String next) {
        return "{\"currentPassword\":\"" + current + "\",\"newPassword\":\"" + next + "\"}";
    }

    private AdminCredential storedCredential() {
        return configCenter.getAdminCredentialDirect("admin").orElseThrow();
    }

    @Test
    void changePasswordReturnsBadRequestOnWrongCurrent() throws Exception {
        mockMvc.perform(post("/v1/admin/account/password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("wrong-pass", "new-pass-99")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("当前口令不正确"));
    }

    @Test
    void changePasswordRejectsWeakNewPassword() throws Exception {
        mockMvc.perform(post("/v1/admin/account/password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("current-pass-1", "short")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void changePasswordReturnsOkAndCredentialTakesEffect() throws Exception {
        mockMvc.perform(post("/v1/admin/account/password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("current-pass-1", "new-pass-99")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true));

        assertTrue(encoder.matches("new-pass-99", storedCredential().passwordHash()),
                "变更后新口令必须能通过认证校验");
        assertFalse(encoder.matches("current-pass-1", storedCredential().passwordHash()),
                "旧口令必须立即失效");
    }
}
