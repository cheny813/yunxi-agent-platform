package io.yunxi.definition;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.List;

/**
 * 定义平面。平台管理员账号凭证：口令只存 BCrypt 哈希，明文不落库、不落配置、不进审计。
 *
 * <p>账号同时承载管理面授权：状态（停用拒绝认证）、菜单权限码（{@link AdminMenuCatalog}）与
 * 数据权限（租户白名单）。真相源是配置中心 {@code admin_credential} kind 行；认证与授权
 * 路径一律直读，变更即时全局生效。</p>
 *
 * <p>三参构造器创建全权限账号：默认 ACTIVE + 全部菜单 + 全租户。</p>
 *
 * @param username          管理员用户名
 * @param passwordHash      口令的 BCrypt 哈希
 * @param updatedAt         最近一次凭证/授权变更时刻（ISO-8601）
 * @param status            账号状态
 * @param menuPermissions   授权的菜单码；含 {@code *} 表示全部
 * @param tenantScope       数据权限范围
 * @param allowedTenantIds  白名单租户（LIST 范围时生效）
 */
public record AdminCredential(
        String username,
        String passwordHash,
        String updatedAt,
        AdminAccountStatus status,
        List<String> menuPermissions,
        AdminTenantScope tenantScope,
        List<String> allowedTenantIds) {

    /** 紧凑构造器：缺省字段归一，并冻结集合快照。 */
    public AdminCredential {
        status = status == null ? AdminAccountStatus.ACTIVE : status;
        menuPermissions = menuPermissions == null || menuPermissions.isEmpty()
                ? List.of(AdminMenuCatalog.ALL) : List.copyOf(menuPermissions);
        tenantScope = tenantScope == null ? AdminTenantScope.ALL : tenantScope;
        allowedTenantIds = allowedTenantIds == null ? List.of() : List.copyOf(allowedTenantIds);
    }

    /** 首启播种 / 存量账号：全部菜单 + 全租户数据权限。 */
    public AdminCredential(String username, String passwordHash, String updatedAt) {
        this(username, passwordHash, updatedAt, AdminAccountStatus.ACTIVE,
                List.of(AdminMenuCatalog.ALL), AdminTenantScope.ALL, List.of());
    }

    /** 构造一个全权限账号。 */
    public static AdminCredential fullAccess(String username, String passwordHash) {
        return new AdminCredential(username, passwordHash, java.time.Instant.now().toString());
    }

    /** 账号是否可登录（派生判定，不参与 JSON 持久化）。 */
    @JsonIgnore
    public boolean isActive() {
        return status == AdminAccountStatus.ACTIVE;
    }

    /** 是否拥有给定菜单码权限（通配码命中全部）。 */
    public boolean hasMenu(String code) {
        return menuPermissions.contains(AdminMenuCatalog.ALL)
                || (code != null && menuPermissions.contains(code));
    }

    /** 是否可访问给定租户的数据（全租户范围恒真；空/全局 tenantId 不参与数据过滤）。 */
    public boolean canAccessTenant(String tenantId) {
        return tenantScope == AdminTenantScope.ALL
                || tenantId == null || tenantId.isBlank()
                || allowedTenantIds.contains(tenantId);
    }
}
