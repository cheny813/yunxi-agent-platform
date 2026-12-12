package io.yunxi.app;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.AdminCredential;
import java.time.Instant;
import java.util.Objects;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * 平台管理员账号的单一服务入口：首启播种与口令变更。
 *
 * <p>口令真相源是配置中心的 {@code admin_credential} kind 行（BCrypt 哈希，明文不落库）。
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
}
