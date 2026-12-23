package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.yunxi.app.config.IdentityProperties;
import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.definition.AdminTenantScope;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/** 账号写操作闸门：仅全权限管理员可创建/停用/删除/授权账号。 */
class AdminAccountWriteGuardTest {

    private InMemoryConfigCenter configCenter;
    private AdminAccountService service;
    private IdentityProperties identityProperties;
    private AdminAccountWriteGuard guard;

    @BeforeEach
    void setUp() {
        configCenter = new InMemoryConfigCenter();
        SecurityProperties properties = new SecurityProperties();
        properties.setUserPassword("seed-pass-1");
        service = new AdminAccountService(configCenter, properties, new BCryptPasswordEncoder());
        service.ensureSeeded();
        service.createUser("restricted", "restricted-pass");
        service.grantUser("restricted", List.of("/users"), AdminTenantScope.LIST, List.of("t1"));
        identityProperties = new IdentityProperties();
        guard = new AdminAccountWriteGuard(new AdminIdentityResolver(service, identityProperties));
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void restrictedAdminCannotWriteAccounts() {
        SecurityContextHolder.getContext().setAuthentication(
                new PreAuthenticatedAuthenticationToken("restricted", null, List.of()));

        assertThrows(AccessDeniedException.class, guard::requireFullAccess);
    }

    @Test
    void fullAdminCanWriteAccounts() {
        SecurityContextHolder.getContext().setAuthentication(
                new PreAuthenticatedAuthenticationToken("admin", null, List.of()));

        assertDoesNotThrow(guard::requireFullAccess);
    }

    @Test
    void whitelistedJwtAdminCanWriteAccounts() {
        identityProperties.setAdminUsers(Set.of("jwt-admin"));
        SecurityContextHolder.getContext().setAuthentication(
                new PreAuthenticatedAuthenticationToken("jwt-admin", null, List.of()));

        assertDoesNotThrow(guard::requireFullAccess);
    }
}
