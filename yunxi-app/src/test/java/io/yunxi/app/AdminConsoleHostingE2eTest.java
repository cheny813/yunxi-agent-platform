package io.yunxi.app;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 管理控制台托管契约：控制台为独立前端部署，本服务不分发其静态资源，也不放行 /admin/**——
 * 匿名访问一律落入统一认证（401），防止"放行静态外壳"的死规则回潮；业务数据由
 * /v1/admin/** 提供且受管理员角色校验。
 */
@SpringBootTest
@AutoConfigureMockMvc
class AdminConsoleHostingE2eTest {

    @Autowired
    private MockMvc mockMvc;

    @DynamicPropertySource
    static void securityProperties(DynamicPropertyRegistry registry) {
        registry.add("yunxi.security.user-name", () -> "admin");
        registry.add("yunxi.security.user-password", () -> "test-secret");
        registry.add("yunxi.security.reset-admin-credential", () -> "true");
    }

    @Test
    void adminConsolePathIsNotAnonymouslyReachable() throws Exception {
        mockMvc.perform(get("/admin/index.html")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/admin")).andExpect(status().isUnauthorized());
    }

    @Test
    void adminData_requiresAuthentication() throws Exception {
        mockMvc.perform(get("/v1/admin/applications")).andExpect(status().isUnauthorized());
    }
}
