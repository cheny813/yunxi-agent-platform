package io.yunxi.app;

import io.yunxi.definition.AdminCredential;
import io.yunxi.definition.AdminMenuCatalog;
import io.yunxi.definition.AdminTenantScope;
import java.util.Objects;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

/** 管理员账号写操作闸门：只有 ACTIVE 且菜单/租户均为全权限的账号可变更账号。 */
@Component
public class AdminAccountWriteGuard {

    private final AdminIdentityResolver identityResolver;

    public AdminAccountWriteGuard(AdminIdentityResolver identityResolver) {
        this.identityResolver = Objects.requireNonNull(identityResolver, "identityResolver");
    }

    /** 校验当前操作者为全权限管理员，否则拒绝（403）。 */
    public void requireFullAccess() {
        AdminCredential operator = identityResolver.current();
        if (!operator.isActive() || !operator.hasMenu(AdminMenuCatalog.ALL)
                || operator.tenantScope() != AdminTenantScope.ALL) {
            throw new AccessDeniedException("只有全权限管理员可管理账号与授权");
        }
    }
}
