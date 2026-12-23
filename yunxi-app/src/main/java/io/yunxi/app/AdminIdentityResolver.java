package io.yunxi.app;

import io.yunxi.app.config.IdentityProperties;
import io.yunxi.definition.AdminCredential;
import java.util.Objects;
import java.util.Optional;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * 管理身份解析：把当前认证主体统一解析为 {@link AdminCredential} 授权视图。
 *
 * <p>Basic 主体直读配置中心凭证，JWT 管理白名单主体映射为全权限视图。授权判定只在此处取主体，
 * 数据权限切面与账号写闸门共用同一解析结果。</p>
 */
@Component
public class AdminIdentityResolver {

    private final AdminAccountService adminAccountService;
    private final IdentityProperties identityProperties;

    public AdminIdentityResolver(AdminAccountService adminAccountService,
            IdentityProperties identityProperties) {
        this.adminAccountService = Objects.requireNonNull(adminAccountService, "adminAccountService");
        this.identityProperties = Objects.requireNonNull(identityProperties, "identityProperties");
    }

    /** 解析当前主体；无认证、未知主体或停用账号一律拒绝。 */
    public AdminCredential current() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new AccessDeniedException("管理面需要认证");
        }
        String username = authentication.getName();
        if (username == null || username.isBlank()) {
            throw new AccessDeniedException("管理面主体为空");
        }
        Optional<AdminCredential> stored = adminAccountService.findCredential(username);
        if (stored.isPresent()) {
            AdminCredential credential = stored.get();
            if (!credential.isActive()) {
                throw new AccessDeniedException("账号已停用: " + username);
            }
            return credential;
        }
        if (identityProperties.getAdminUsers().contains(username)) {
            return AdminCredential.fullAccess(username, "");
        }
        throw new AccessDeniedException("管理账号未授权: " + username);
    }
}
