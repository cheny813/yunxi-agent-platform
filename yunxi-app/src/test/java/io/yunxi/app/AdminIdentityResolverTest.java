package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yunxi.app.config.IdentityProperties;
import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.definition.AdminCredential;
import io.yunxi.definition.AdminTenantScope;
import io.yunxi.runtime.tenant.CallIdentity;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/** 管理身份解析：Basic 账号走凭证真相源，JWT 白名单主体映射为合成全权限视图。 */
class AdminIdentityResolverTest {

    private AdminIdentityResolver resolver;
    private InMemoryConfigCenter configCenter;
    private IdentityProperties identityProperties;

    @BeforeEach
    void setUp() {
        configCenter = new InMemoryConfigCenter();
        SecurityProperties properties = new SecurityProperties();
        properties.setUserPassword("seed-pass-1");
        AdminAccountService service = new AdminAccountService(configCenter, properties,
                new BCryptPasswordEncoder());
        service.ensureSeeded();
        identityProperties = new IdentityProperties();
        resolver = new AdminIdentityResolver(service, identityProperties);
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void basicPrincipalResolvesStoredCredential() {
        SecurityContextHolder.getContext().setAuthentication(
                new PreAuthenticatedAuthenticationToken("admin", null, List.of()));

        AdminCredential credential = resolver.current();

        assertEquals("admin", credential.username());
        assertTrue(credential.hasMenu("*"));
        assertEquals(AdminTenantScope.ALL, credential.tenantScope());
    }

    @Test
    void whitelistedJwtPrincipalResolvesSyntheticFullAccess() {
        identityProperties.setAdminUsers(Set.of("jwt-admin"));
        CallIdentity call = new CallIdentity("t1", "jwt-admin", "app-1");
        SecurityContextHolder.getContext().setAuthentication(
                new PreAuthenticatedAuthenticationToken(call, null, List.of()));

        AdminCredential credential = resolver.current();

        assertEquals("jwt-admin", credential.username());
        assertTrue(credential.hasMenu("*"));
        assertEquals(AdminTenantScope.ALL, credential.tenantScope());
    }

    @Test
    void unknownPrincipalIsDenied() {
        CallIdentity call = new CallIdentity("t1", "outsider", "app-1");
        SecurityContextHolder.getContext().setAuthentication(
                new PreAuthenticatedAuthenticationToken(call, null, List.of()));

        assertThrows(AccessDeniedException.class, resolver::current);
    }

    @Test
    void missingAuthenticationIsDenied() {
        assertThrows(AccessDeniedException.class, resolver::current);
    }
}
