package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.AdminCredential;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 新增管理员账号的真实认证链路：账号经配置中心落库后，新账号凭 Basic 认证立即可达
 * /v1/admin/**（认证路径直读共享真相源，不依赖播种用户名），未认证访问仍 401。
 */
@SpringBootTest
@AutoConfigureMockMvc
class AdminUserAuthE2eTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ConfigCenter configCenter;
    @Autowired
    private PasswordEncoder passwordEncoder;

    @DynamicPropertySource
    static void securityProperties(DynamicPropertyRegistry registry) {
        registry.add("yunxi.security.user-name", () -> "admin");
        registry.add("yunxi.security.user-password", () -> "test-secret");
        registry.add("yunxi.security.reset-admin-credential", () -> "true");
        registry.add("yunxi.identity.admin-users", () -> "jwt-admin");
    }

    @Test
    void createdUserAuthenticatesThroughRealSecurityChain() throws Exception {
        configCenter.registerAdminCredential(new AdminCredential(
                "e2e-user", passwordEncoder.encode("e2e-pass-123"), Instant.now().toString()));

        // 新账号与播种管理员走同一认证链路，可读取账号列表（不携带口令哈希）。
        mockMvc.perform(get("/v1/admin/users")
                        .header("Authorization", basic("e2e-user", "e2e-pass-123")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.users[?(@.username == 'e2e-user')]").exists())
                .andExpect(jsonPath("$.users[?(@.username == 'e2e-user')].passwordHash").isEmpty());

        // 新账号具备与播种管理员一致的管理权限（菜单/数据权限暂不区分）。
        String uniqueUser = "second-" + System.currentTimeMillis();
        mockMvc.perform(post("/v1/admin/users")
                        .header("Authorization", basic("e2e-user", "e2e-pass-123"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + uniqueUser + "\",\"password\":\"second-pass-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(true));

        mockMvc.perform(get("/v1/admin/users")).andExpect(status().isUnauthorized());
    }

    @Test
    void disabledUserCannotAuthenticate() throws Exception {
        configCenter.registerAdminCredential(new AdminCredential("disabled-user",
                passwordEncoder.encode("disabled-pass-1"), Instant.now().toString(),
                io.yunxi.definition.AdminAccountStatus.DISABLED,
                java.util.List.of(io.yunxi.definition.AdminMenuCatalog.ALL),
                io.yunxi.definition.AdminTenantScope.ALL, java.util.List.of()));

        mockMvc.perform(get("/v1/admin/users")
                        .header("Authorization", basic("disabled-user", "disabled-pass-1")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void meEndpointReturnsCurrentUserAuthorization() throws Exception {
        configCenter.registerAdminCredential(new AdminCredential("scope-user",
                passwordEncoder.encode("scope-pass-1"), Instant.now().toString(),
                io.yunxi.definition.AdminAccountStatus.ACTIVE,
                java.util.List.of("/tenants", "/quota"),
                io.yunxi.definition.AdminTenantScope.LIST, java.util.List.of("t1", "t2")));

        mockMvc.perform(get("/v1/admin/users/me")
                        .header("Authorization", basic("scope-user", "scope-pass-1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("scope-user"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.menuPermissions[0]").value("/tenants"))
                .andExpect(jsonPath("$.tenantScope").value("LIST"))
                .andExpect(jsonPath("$.allowedTenantIds[1]").value("t2"));
    }

    @Test
    void tenantScopedUserCannotAccessOtherTenantsData() throws Exception {
        configCenter.registerAdminCredential(new AdminCredential("scope-user",
                passwordEncoder.encode("scope-pass-1"), Instant.now().toString(),
                io.yunxi.definition.AdminAccountStatus.ACTIVE,
                java.util.List.of("/tenants", "/quota"),
                io.yunxi.definition.AdminTenantScope.LIST, java.util.List.of("t1")));

        String auth = basic("scope-user", "scope-pass-1");
        mockMvc.perform(get("/v1/admin/audit?tenantId=t1").header("Authorization", auth))
                .andExpect(status().isOk());
        mockMvc.perform(get("/v1/admin/audit?tenantId=t2").header("Authorization", auth))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/v1/admin/quota/tenants/t2").header("Authorization", auth))
                .andExpect(status().isForbidden());
    }

    @Test
    void restrictedAdminCannotEscalatePrivileges() throws Exception {
        configCenter.registerAdminCredential(new AdminCredential("escalator",
                passwordEncoder.encode("escalator-pass"), Instant.now().toString(),
                io.yunxi.definition.AdminAccountStatus.ACTIVE,
                java.util.List.of("/users"), io.yunxi.definition.AdminTenantScope.LIST,
                java.util.List.of("t1")));

        mockMvc.perform(put("/v1/admin/users/escalator/grant")
                        .header("Authorization", basic("escalator", "escalator-pass"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"menuPermissions\":[\"*\"],\"tenantScope\":\"ALL\","
                                + "\"allowedTenantIds\":[]}"))
                .andExpect(status().isForbidden());

        assertEquals(io.yunxi.definition.AdminTenantScope.LIST,
                configCenter.getAdminCredentialDirect("escalator").orElseThrow().tenantScope());
    }

    @Test
    void appIdResourceScopeIsEnforced() throws Exception {
        configCenter.registerApplication(io.yunxi.definition.RegisteredApplication.active(
                "scope-app", "t2", "跨租户应用", false));
        configCenter.registerAdminCredential(new AdminCredential("scope-user",
                passwordEncoder.encode("scope-pass-1"), Instant.now().toString(),
                io.yunxi.definition.AdminAccountStatus.ACTIVE,
                java.util.List.of("/applications"), io.yunxi.definition.AdminTenantScope.LIST,
                java.util.List.of("t1")));

        mockMvc.perform(patch("/v1/admin/applications/scope-app/status")
                        .header("Authorization", basic("scope-user", "scope-pass-1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"SUSPENDED\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(patch("/v1/admin/applications/scope-app/status")
                        .header("Authorization", basic("admin", "test-secret"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"SUSPENDED\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void menuCatalogIsExposedForGrantForm() throws Exception {
        mockMvc.perform(get("/v1/admin/users/menu-catalog")
                        .header("Authorization", basic("admin", "test-secret")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.codes").isArray());
    }

    @Test
    void credentialCreateBodyAppIdScopeIsEnforced() throws Exception {
        configCenter.registerApplication(io.yunxi.definition.RegisteredApplication.active(
                "body-app-own", "t1", "本租户应用", false));
        configCenter.registerApplication(io.yunxi.definition.RegisteredApplication.active(
                "body-app-other", "t2", "他租户应用", false));
        configCenter.registerAdminCredential(new AdminCredential("body-scope-user",
                passwordEncoder.encode("body-pass-1"), Instant.now().toString(),
                io.yunxi.definition.AdminAccountStatus.ACTIVE,
                java.util.List.of("/applications"), io.yunxi.definition.AdminTenantScope.LIST,
                java.util.List.of("t1")));
        String auth = basic("body-scope-user", "body-pass-1");
        String suffix = Long.toString(System.currentTimeMillis());
        String deniedKey = "denied-key-" + suffix;
        String allowedKey = "allowed-key-" + suffix;

        mockMvc.perform(post("/v1/admin/application-credentials")
                        .header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"appId\":\"body-app-other\",\"keyId\":\"" + deniedKey + "\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/v1/admin/application-credentials")
                        .header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"appId\":\"body-app-own\",\"keyId\":\"" + allowedKey + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.credential.appId").value("body-app-own"));
    }

    @Test
    void whitelistedJwtPrincipalCanReadMe() throws Exception {
        io.yunxi.runtime.tenant.CallIdentity call =
                new io.yunxi.runtime.tenant.CallIdentity("t9", "jwt-admin", "app-1");
        var authentication = new PreAuthenticatedAuthenticationToken(call, null,
                java.util.List.of(new SimpleGrantedAuthority("ROLE_PLATFORM_ADMIN")));

        mockMvc.perform(get("/v1/admin/users/me").with(authentication(authentication)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("jwt-admin"))
                .andExpect(jsonPath("$.tenantScope").value("ALL"));
    }

    private static String basic(String username, String password) {
        return "Basic " + Base64.getEncoder()
                .encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8));
    }
}
