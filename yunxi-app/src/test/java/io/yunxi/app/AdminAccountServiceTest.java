package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.definition.AdminAccountStatus;
import io.yunxi.definition.AdminCredential;
import io.yunxi.definition.AdminMenuCatalog;
import io.yunxi.definition.AdminTenantScope;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/** {@link AdminAccountService} 行为测试：首启播种、数据库为准、重置通道、口令变更校验与用户管理。 */
class AdminAccountServiceTest {

    private InMemoryConfigCenter configCenter;
    private SecurityProperties properties;
    private AdminAccountService service;

    @BeforeEach
    void setUp() {
        configCenter = new InMemoryConfigCenter();
        properties = new SecurityProperties();
        properties.setUserPassword("seed-pass-1");
        service = new AdminAccountService(configCenter, properties, new BCryptPasswordEncoder());
    }

    /** 库中无凭证时用配置口令播种（BCrypt 哈希落库，明文不落库）。 */
    @Test
    void ensureSeededWritesBcryptHashWhenAbsent() {
        service.ensureSeeded();

        AdminCredential credential = configCenter.getAdminCredential("admin").orElseThrow();
        assertEquals("admin", credential.username());
        assertTrue(credential.passwordHash().startsWith("$2"),
                "落库的必须是 BCrypt 哈希而非明文");
    }

    /** 库中已有凭证时数据库为准：配置口令变化不再参与认证。 */
    @Test
    void ensureSeededKeepsDatabaseWhenPresent() {
        service.ensureSeeded();
        properties.setUserPassword("changed-in-config");
        service.ensureSeeded();

        AdminCredential credential = configCenter.getAdminCredential("admin").orElseThrow();
        assertTrue(new BCryptPasswordEncoder().matches("seed-pass-1", credential.passwordHash()),
                "配置变化不得覆盖库中凭证（数据库为准）");
    }

    /** 无凭证且配置口令缺失时拒绝启动（fail-closed）。 */
    @Test
    void ensureSeededFailsClosedWithoutAnyPassword() {
        properties.setUserPassword(null);

        assertThrows(IllegalStateException.class, service::ensureSeeded,
                "既无库中凭证又无配置口令，平台不得以无管理员账号启动");
    }

    /** 重置通道：显式开启后覆盖库中凭证（口令找回）；未开时维持数据库为准。 */
    @Test
    void resetOverwritesExistingCredentialOnlyWhenEnabled() {
        service.ensureSeeded();
        properties.setUserPassword("recovered-pass");
        service.ensureSeeded();
        assertTrue(new BCryptPasswordEncoder().matches("seed-pass-1",
                configCenter.getAdminCredential("admin").orElseThrow().passwordHash()),
                "未开重置时配置不得覆盖库中凭证");

        properties.setResetAdminCredential(true);
        service.ensureSeeded();
        assertTrue(new BCryptPasswordEncoder().matches("recovered-pass",
                configCenter.getAdminCredential("admin").orElseThrow().passwordHash()),
                "重置通道开启后配置口令覆盖库中凭证");
    }

    /** 重置开启但配置口令缺失属无效组合，拒绝启动。 */
    @Test
    void resetWithoutPasswordIsRejected() {
        properties.setResetAdminCredential(true);
        properties.setUserPassword(null);

        assertThrows(IllegalStateException.class, service::ensureSeeded,
                "重置必须同时提供新口令");
    }

    /** 修改口令：当前口令校验通过后新口令立即生效，旧口令失效。 */
    @Test
    void changePasswordReplacesHashAndInvalidatesOld() {
        service.ensureSeeded();

        service.changePassword("seed-pass-1", "new-pass-99");

        AdminCredential credential = configCenter.getAdminCredential("admin").orElseThrow();
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        assertTrue(encoder.matches("new-pass-99", credential.passwordHash()));
        assertFalse(encoder.matches("seed-pass-1", credential.passwordHash()));
    }

    /** 当前口令错误 / 新口令过短 / 新口令与当前相同，一律拒绝且不落库。 */
    @Test
    void changePasswordRejectsInvalidInput() {
        service.ensureSeeded();
        String hashBefore = configCenter.getAdminCredential("admin").orElseThrow().passwordHash();

        assertThrows(IllegalArgumentException.class, () -> service.changePassword("wrong", "new-pass-99"));
        assertThrows(IllegalArgumentException.class, () -> service.changePassword("seed-pass-1", "short"));
        assertThrows(IllegalArgumentException.class, () -> service.changePassword("seed-pass-1", "seed-pass-1"));

        assertEquals(hashBefore, configCenter.getAdminCredential("admin").orElseThrow().passwordHash(),
                "任何被拒绝的变更都不得改动库中凭证");
    }

    /** 创建用户：BCrypt 哈希落库，列表返回用户名与更新时刻且不携带口令哈希。 */
    @Test
    void createUserStoresHashAndListsUsers() {
        service.ensureSeeded();

        assertTrue(service.createUser("ops-user", "ops-pass-123"), "新用户首次创建应成功");

        AdminCredential credential = configCenter.getAdminCredential("ops-user").orElseThrow();
        assertTrue(credential.passwordHash().startsWith("$2"), "新用户口令必须以 BCrypt 哈希落库");
        assertTrue(new BCryptPasswordEncoder().matches("ops-pass-123", credential.passwordHash()));

        List<AdminAccountService.AdminUserSummary> users = service.listUsers();
        assertEquals(2, users.size());
        assertTrue(users.stream().anyMatch(u -> "admin".equals(u.username())));
        assertTrue(users.stream().anyMatch(u ->
                "ops-user".equals(u.username()) && u.updatedAt() != null && !u.updatedAt().isBlank()));
        assertTrue(users.stream().noneMatch(u -> u.username() == null || u.username().isBlank()));
    }

    /** 用户名重复拒绝创建且不覆盖既有口令。 */
    @Test
    void createUserRejectsDuplicateWithoutOverwrite() {
        service.ensureSeeded();
        assertTrue(service.createUser("ops-user", "ops-pass-123"));
        String hashBefore = configCenter.getAdminCredential("ops-user").orElseThrow().passwordHash();

        assertFalse(service.createUser("ops-user", "other-pass-1"), "重名创建必须失败");
        assertEquals(hashBefore, configCenter.getAdminCredential("ops-user").orElseThrow().passwordHash(),
                "重名创建不得覆盖既有口令");
    }

    /** 非法用户名与过短口令拒绝，且任何被拒绝的创建都不得落库。 */
    @Test
    void createUserRejectsInvalidInput() {
        service.ensureSeeded();

        assertThrows(IllegalArgumentException.class, () -> service.createUser(null, "ops-pass-123"));
        assertThrows(IllegalArgumentException.class, () -> service.createUser("", "ops-pass-123"));
        assertThrows(IllegalArgumentException.class, () -> service.createUser("bad name!", "ops-pass-123"));
        assertThrows(IllegalArgumentException.class, () -> service.createUser("ops-user", "short"));
        assertThrows(IllegalArgumentException.class, () -> service.createUser("ops-user", null));

        assertEquals(1, configCenter.listAdminCredentials().size(), "被拒绝的创建不得落库");
    }

    /** 停用账号：状态落库、列表可见、不可再用于认证（认证链路测试见 AdminUserAuthE2eTest）。 */
    @Test
    void disableAndEnableUserPersistStatus() {
        service.ensureSeeded();
        service.createUser("ops-user", "ops-pass-123");

        service.disableUser("ops-user");
        assertEquals(AdminAccountStatus.DISABLED,
                configCenter.getAdminCredential("ops-user").orElseThrow().status());
        assertTrue(service.listUsers().stream().anyMatch(u ->
                "ops-user".equals(u.username()) && u.status() == AdminAccountStatus.DISABLED));

        service.enableUser("ops-user");
        assertEquals(AdminAccountStatus.ACTIVE,
                configCenter.getAdminCredential("ops-user").orElseThrow().status());
    }

    /** 删除账号：从真相源移除；最后一个 ACTIVE 全权限管理员不可删除（防自锁）。 */
    @Test
    void deleteUserRemovesCredentialButKeepsLastFullAdmin() {
        service.ensureSeeded();
        service.createUser("ops-user", "ops-pass-123");
        service.grantUser("ops-user", List.of("/tenants"), AdminTenantScope.LIST, List.of("t1"));

        assertThrows(IllegalArgumentException.class, () -> service.deleteUser("admin"),
                "最后一个全权限管理员不得删除");
        assertTrue(service.deleteUser("ops-user"));
        assertTrue(configCenter.getAdminCredential("ops-user").isEmpty());
        assertFalse(service.deleteUser("ops-user"), "删除不存在的账号返回 false");
    }

    /** 最后一个全权限管理员即使名下还有其他账号，也不得被停用（防自锁）。 */
    @Test
    void disableLastFullAdminIsRejected() {
        service.ensureSeeded();
        service.createUser("ops-user", "ops-pass-123");
        service.grantUser("ops-user", List.of("/tenants"), AdminTenantScope.LIST, List.of("t1"));

        assertThrows(IllegalArgumentException.class, () -> service.disableUser("admin"));
    }

    /** 授权：菜单权限与租户白名单落库并回读一致；非法菜单码与空租户列表拒绝。 */
    @Test
    void grantUserPersistsMenuAndTenantScope() {
        service.ensureSeeded();
        service.createUser("ops-user", "ops-pass-123");

        service.grantUser("ops-user", List.of("/tenants", "/quota"),
                AdminTenantScope.LIST, List.of("t1", "t2"));

        AdminCredential granted = configCenter.getAdminCredential("ops-user").orElseThrow();
        assertEquals(List.of("/tenants", "/quota"), granted.menuPermissions());
        assertEquals(AdminTenantScope.LIST, granted.tenantScope());
        assertEquals(List.of("t1", "t2"), granted.allowedTenantIds());

        assertThrows(IllegalArgumentException.class, () -> service.grantUser("ops-user",
                List.of("/not-a-menu"), AdminTenantScope.ALL, List.of()));
        assertThrows(IllegalArgumentException.class, () -> service.grantUser("ops-user",
                List.of(AdminMenuCatalog.ALL), AdminTenantScope.LIST, List.of()));
        assertThrows(IllegalArgumentException.class, () -> service.grantUser("missing-user",
                List.of(AdminMenuCatalog.ALL), AdminTenantScope.ALL, List.of()));
    }
}
