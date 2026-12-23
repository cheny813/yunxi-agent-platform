package io.yunxi.app;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.AdminAccountStatus;
import io.yunxi.definition.AdminCredential;
import io.yunxi.definition.AdminMenuCatalog;
import io.yunxi.definition.AdminTenantScope;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * 平台管理员账号的单一服务入口：播种、口令变更、生命周期与授权。
 *
 * <p>口令与授权真相源是配置中心的 {@code admin_credential} kind 行（BCrypt 哈希，明文不落库）。
 * 配置 {@code yunxi.security.user-password} 只作首启播种种子：库中已有凭证后配置不再参与认证，
 * 「数据库为准」保证管理端修改的口令在重启后依然有效。库中无凭证且配置口令缺失时拒绝启动
 * （fail-closed），绝不以无管理员账号的状态暴露管理面。</p>
 */
@Component
public class AdminAccountService {

    /** 配置中心：管理员凭证的共享真相源。 */
    private final ConfigCenter configCenter;
    /** 平台安全属性：提供播种用的用户名与初始口令。 */
    private final SecurityProperties securityProperties;
    /** BCrypt 编码器：与认证校验锁定同一实现。 */
    private final PasswordEncoder passwordEncoder;

    /** 注入配置中心、安全属性与口令编码器。 */
    public AdminAccountService(ConfigCenter configCenter, SecurityProperties securityProperties,
            PasswordEncoder passwordEncoder) {
        this.configCenter = Objects.requireNonNull(configCenter, "configCenter");
        this.securityProperties = Objects.requireNonNull(securityProperties, "securityProperties");
        this.passwordEncoder = Objects.requireNonNull(passwordEncoder, "passwordEncoder");
    }

    /** 管理员用户名（由配置提供，与入站 Basic 认证的用户名同源）。 */
    public String username() {
        return securityProperties.getUserName();
    }

    /**
     * 启动期管理员凭证就位：库中无凭证时用配置口令播种；{@code reset-admin-credential=true}
     * 且配置口令齐备时覆盖库中凭证（口令找回通道）；否则数据库为准，配置不再参与。
     * 无凭证且配置口令缺失时抛出异常拒绝启动。
     */
    public void ensureSeeded() {
        boolean reset = securityProperties.isResetAdminCredential();
        String password = securityProperties.getUserPassword();
        if (reset && (password == null || password.isBlank())) {
            throw new IllegalStateException(
                    "yunxi.security.reset-admin-credential=true 要求同时配置 yunxi.security.user-password"
                            + "（重置必须提供新口令），平台拒绝以无效组合启动。");
        }
        if (!reset && configCenter.getAdminCredentialDirect(username()).isPresent()) {
            return;
        }
        if (password == null || password.isBlank()) {
            throw new IllegalStateException(
                    "管理员账号尚未初始化且 yunxi.security.user-password 未配置：平台拒绝以无管理员账号启动。"
                            + "请通过 yunxi.security.user-password（或环境变量 YUNXI_SECURITY_USER_PASSWORD）设置初始口令，"
                            + "或用 reset-admin-credential=true 显式重置。");
        }
        configCenter.registerAdminCredential(new AdminCredential(
                username(), passwordEncoder.encode(password), Instant.now().toString()));
    }

    /**
     * 修改口令：校验当前口令与新口令强度后 BCrypt 落库，认证路径直读共享后端，变更即时全局生效。
     * 当前口令错误 / 新口令不满足强度 / 与当前口令相同均抛 {@link IllegalArgumentException}。
     */
    public void changePassword(String currentPassword, String newPassword) {
        AdminCredential credential = configCenter.getAdminCredentialDirect(username())
                .orElseThrow(() -> new IllegalStateException("管理员账号尚未初始化，无法修改口令"));
        if (!passwordEncoder.matches(currentPassword == null ? "" : currentPassword,
                credential.passwordHash())) {
            throw new IllegalArgumentException("当前口令不正确");
        }
        if (newPassword == null || newPassword.length() < MIN_PASSWORD_LENGTH) {
            throw new IllegalArgumentException("新口令长度不得少于 " + MIN_PASSWORD_LENGTH + " 位");
        }
        if (passwordEncoder.matches(newPassword, credential.passwordHash())) {
            throw new IllegalArgumentException("新口令不得与当前口令相同");
        }
        configCenter.registerAdminCredential(new AdminCredential(
                username(), passwordEncoder.encode(newPassword), Instant.now().toString()));
    }

    /** 新口令最小长度。 */
    static final int MIN_PASSWORD_LENGTH = 8;

    /** 用户名格式：字母、数字、下划线、点、连字符，1–64 位。 */
    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[A-Za-z0-9_.-]{1,64}$");

    /**
     * 创建平台管理员账号：用户名唯一（原子判重，重名返回 {@code false} 且不覆盖既有凭证），
     * 口令强度与 {@link #changePassword(String, String)} 同口径。BCrypt 哈希落库，明文不落库。
     *
     * @throws IllegalArgumentException 用户名或口令不合规
     */
    public boolean createUser(String username, String password) {
        if (username == null || !USERNAME_PATTERN.matcher(username).matches()) {
            throw new IllegalArgumentException(
                    "用户名只能包含字母、数字、下划线、点和连字符，长度 1–64 位");
        }
        if (password == null || password.length() < MIN_PASSWORD_LENGTH) {
            throw new IllegalArgumentException("口令长度不得少于 " + MIN_PASSWORD_LENGTH + " 位");
        }
        return configCenter.registerAdminCredentialIfAbsent(new AdminCredential(
                username, passwordEncoder.encode(password), Instant.now().toString()));
    }

    /** 返回全部平台管理员账号摘要（按用户名排序，不携带口令哈希）。 */
    public List<AdminUserSummary> listUsers() {
        return configCenter.listAdminCredentials().stream()
                .map(c -> new AdminUserSummary(c.username(), c.status(), c.updatedAt(),
                        c.menuPermissions(), c.tenantScope(), c.allowedTenantIds()))
                .sorted(Comparator.comparing(AdminUserSummary::username))
                .toList();
    }

    /** 管理员账号摘要：对外暴露用户名、状态与授权信息，不携带口令哈希。 */
    public record AdminUserSummary(String username, AdminAccountStatus status, String updatedAt,
            List<String> menuPermissions, AdminTenantScope tenantScope, List<String> allowedTenantIds) {
    }

    /** 停用账号：认证路径随即拒绝；最后一个 ACTIVE 全权限管理员不可停用。 */
    public void disableUser(String username) {
        AdminCredential target = requireUser(username);
        if (isLastFullAdmin(target)) {
            throw new IllegalArgumentException("最后一个全权限管理员不可停用（防自锁）");
        }
        if (target.status() == AdminAccountStatus.DISABLED) {
            return;
        }
        save(new AdminCredential(target.username(), target.passwordHash(), Instant.now().toString(),
                AdminAccountStatus.DISABLED, target.menuPermissions(),
                target.tenantScope(), target.allowedTenantIds()));
    }

    /** 重新启用已停用账号。 */
    public void enableUser(String username) {
        AdminCredential target = requireUser(username);
        if (target.status() == AdminAccountStatus.ACTIVE) {
            return;
        }
        save(new AdminCredential(target.username(), target.passwordHash(), Instant.now().toString(),
                AdminAccountStatus.ACTIVE, target.menuPermissions(),
                target.tenantScope(), target.allowedTenantIds()));
    }

    /** 删除账号：不可删除最后一个 ACTIVE 全权限管理员；不存在返回 false。 */
    public boolean deleteUser(String username) {
        AdminCredential target = configCenter.getAdminCredentialDirect(username).orElse(null);
        if (target == null) {
            return false;
        }
        if (isLastFullAdmin(target)) {
            throw new IllegalArgumentException("最后一个全权限管理员不可删除（防自锁）");
        }
        configCenter.removeAdminCredential(username);
        return true;
    }

    /** 授权：菜单权限码与租户数据域一并落库；非法值拒绝。 */
    public void grantUser(String username, List<String> menuPermissions,
            AdminTenantScope tenantScope, List<String> allowedTenantIds) {
        AdminCredential target = requireUser(username);
        if (menuPermissions == null || menuPermissions.isEmpty()
                || menuPermissions.stream().anyMatch(code ->
                        !AdminMenuCatalog.ALL.equals(code) && !AdminMenuCatalog.isKnown(code))) {
            throw new IllegalArgumentException("菜单权限码不合法");
        }
        if (tenantScope == AdminTenantScope.LIST
                && (allowedTenantIds == null || allowedTenantIds.isEmpty())) {
            throw new IllegalArgumentException("白名单租户范围必须指定至少一个租户");
        }
        List<String> tenants = allowedTenantIds == null ? List.of() : allowedTenantIds;
        if (isLastFullAdmin(target) && (tenantScope != AdminTenantScope.ALL
                || !menuPermissions.contains(AdminMenuCatalog.ALL))) {
            throw new IllegalArgumentException("最后一个全权限管理员不可回收自身全权限（防自锁）");
        }
        save(new AdminCredential(target.username(), target.passwordHash(), Instant.now().toString(),
                target.status(), menuPermissions, tenantScope, tenants));
    }

    /** 按用户名读取账号完整授权信息（供 /me 与数据权限切面使用）。 */
    public AdminCredential getCredential(String username) {
        return requireUser(username);
    }

    /** 按用户名查找账号，供统一身份解析区分「凭证账号」与「JWT 白名单主体」。 */
    public Optional<AdminCredential> findCredential(String username) {
        return configCenter.getAdminCredentialDirect(username);
    }

    /** 按用户名读取账号，不存在抛异常。 */
    private AdminCredential requireUser(String username) {
        return configCenter.getAdminCredentialDirect(username)
                .orElseThrow(() -> new IllegalArgumentException("管理员账号不存在: " + username));
    }

    /** 是否为仅存的一个 ACTIVE + 全菜单 + 全租户账号（防自锁判据）。 */
    private boolean isLastFullAdmin(AdminCredential target) {
        if (!target.isActive() || !target.hasMenu(AdminMenuCatalog.ALL)
                || target.tenantScope() != AdminTenantScope.ALL) {
            return false;
        }
        return configCenter.listAdminCredentials().stream().filter(AdminCredential::isActive)
                .filter(c -> c.hasMenu(AdminMenuCatalog.ALL) && c.tenantScope() == AdminTenantScope.ALL)
                .count() <= 1;
    }

    /** 统一写入口：保留变更时刻与读回一致性。 */
    private void save(AdminCredential credential) {
        configCenter.registerAdminCredential(credential);
    }
}
