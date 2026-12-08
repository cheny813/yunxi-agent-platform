package io.yunxi.app;

import static org.assertj.core.api.Assertions.assertThat;

import io.yunxi.runtime.tenant.CallIdentity;
import io.yunxi.runtime.tenant.TenantIdentityResolver;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

/** Bearer 认证的管理员角色判定契约：仅白名单用户获得 ROLE_PLATFORM_ADMIN。 */
class BearerAdminAuthorityTest {

    private static final TenantIdentityResolver RESOLVER = headers -> Optional.of(
            new CallIdentity("t1", "alice", "app-1"));

    @Test
    void adminUserGetsAdminAuthority() throws Exception {
        SecurityContextHolder.clearContext();
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer fake-jwt");
        new BearerIdentityAuthenticationFilter(RESOLVER, Set.of("alice"))
                .doFilter(request, new MockHttpServletResponse(), (req, res) -> {});

        assertThat(SecurityContextHolder.getContext().getAuthentication().getAuthorities())
                .extracting(Object::toString)
                .contains("ROLE_PLATFORM_ADMIN", "ROLE_PLATFORM");
        SecurityContextHolder.clearContext();
    }

    @Test
    void nonAdminUserGetsOnlyPlatformAuthority() throws Exception {
        SecurityContextHolder.clearContext();
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer fake-jwt");
        new BearerIdentityAuthenticationFilter(RESOLVER, Set.of("bob"))
                .doFilter(request, new MockHttpServletResponse(), (req, res) -> {});

        assertThat(SecurityContextHolder.getContext().getAuthentication().getAuthorities())
                .extracting(Object::toString)
                .containsExactly("ROLE_PLATFORM");
        SecurityContextHolder.clearContext();
    }

    @Test
    void nullResolverInDevModePassesThroughWithoutNpe() throws Exception {
        SecurityContextHolder.clearContext();
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer fake-jwt");
        new BearerIdentityAuthenticationFilter(null, Set.of("alice"))
                .doFilter(request, new MockHttpServletResponse(), (req, res) -> {});

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }
}
