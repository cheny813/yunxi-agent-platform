package io.yunxi.definition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** 管理员账号授权模型：状态、菜单权限与租户数据域的判定契约。 */
class AdminCredentialTest {

    @Test
    void legacyThreeArgConstructorKeepsFullAccess() {
        AdminCredential credential = new AdminCredential("admin", "$2hash", "2026-01-01T00:00:00Z");

        assertEquals(AdminAccountStatus.ACTIVE, credential.status());
        assertEquals(List.of(AdminMenuCatalog.ALL), credential.menuPermissions());
        assertEquals(AdminTenantScope.ALL, credential.tenantScope());
        assertTrue(credential.allowedTenantIds().isEmpty());
        assertTrue(credential.isActive());
    }

    @Test
    void menuPermissionSupportsWildcardAndExplicitCodes() {
        AdminCredential all = AdminCredential.fullAccess("admin", "$2hash");
        assertTrue(all.hasMenu("/applications"));
        assertTrue(all.hasMenu("/any-future-menu"));

        AdminCredential limited = new AdminCredential("ops", "$2hash", "now",
                AdminAccountStatus.ACTIVE, List.of("/tenants", "/quota"),
                AdminTenantScope.LIST, List.of("t1"));
        assertTrue(limited.hasMenu("/tenants"));
        assertTrue(limited.hasMenu("/quota"));
        assertFalse(limited.hasMenu("/applications"));
    }

    @Test
    void tenantScopeChecksWhitelistAndGlobalAccess() {
        AdminCredential all = AdminCredential.fullAccess("admin", "$2hash");
        assertTrue(all.canAccessTenant("t-any"));

        AdminCredential limited = new AdminCredential("ops", "$2hash", "now",
                AdminAccountStatus.ACTIVE, List.of(AdminMenuCatalog.ALL),
                AdminTenantScope.LIST, List.of("t1", "t2"));
        assertTrue(limited.canAccessTenant("t1"));
        assertTrue(limited.canAccessTenant("t2"));
        assertFalse(limited.canAccessTenant("t3"));

        AdminCredential disabled = new AdminCredential("old", "$2hash", "now",
                AdminAccountStatus.DISABLED, List.of(AdminMenuCatalog.ALL),
                AdminTenantScope.ALL, List.of());
        assertFalse(disabled.isActive());
    }

    @Test
    void compactConstructorNormalizesNullFieldsFromLegacyRows() {
        AdminCredential legacyRow = new AdminCredential("admin", "$2hash", "now",
                null, null, null, null);

        assertEquals(AdminAccountStatus.ACTIVE, legacyRow.status());
        assertEquals(List.of(AdminMenuCatalog.ALL), legacyRow.menuPermissions());
        assertEquals(AdminTenantScope.ALL, legacyRow.tenantScope());
        assertTrue(legacyRow.allowedTenantIds().isEmpty());
    }

    @Test
    void menuCatalogCoversAllConsoleRoutes() {
        assertTrue(AdminMenuCatalog.CODES.contains("/applications"));
        assertTrue(AdminMenuCatalog.CODES.contains("/users"));
        assertTrue(AdminMenuCatalog.CODES.contains("/account"));
        assertTrue(AdminMenuCatalog.CODES.contains("/quota"));
    }
}
