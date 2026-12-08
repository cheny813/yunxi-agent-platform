package io.yunxi.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.yunxi.runtime.tenant.CallIdentity;
import io.yunxi.runtime.tenant.TenantIdentityResolver;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 架构约束回归：认证过滤器不得依赖 {@link OncePerRequestFilter} 的 request-attribute 去重。
 *
 * <p>真实容器实证：异步响应处理中容器复用 request 对象，OncePerRequestFilter 的
 * alreadyFiltered 标记残留导致后续请求被跳过 → SecurityContext 为匿名 → 401。
 * 直接实现 {@code jakarta.servlet.Filter} 每次调用都执行认证，消除该副作用。</p>
 */
class BearerFilterDispatchTest {

    private static final String AUTH_HEADER = "Bearer valid-token";

    @Test
    void filterIsNotOncePerRequestFilter() {
        assertThat(new BearerIdentityAuthenticationFilter(resolverStub(), java.util.Set.of()))
                .isNotInstanceOf(OncePerRequestFilter.class);
    }

    @Test
    void sameRequestPassedTwice_authenticatesBothTimes() throws Exception {
        TenantIdentityResolver resolver = resolverStub();
        BearerIdentityAuthenticationFilter filter = new BearerIdentityAuthenticationFilter(resolver, java.util.Set.of());

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/v1/chat/completions");
        request.addHeader("Authorization", AUTH_HEADER);
        FilterChain chain = (ServletRequest req, ServletResponse res) -> { };
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);
        filter.doFilter(request, response, chain);

        verify(resolver, times(2)).resolve(any());
    }

    private static TenantIdentityResolver resolverStub() {
        TenantIdentityResolver resolver = mock(TenantIdentityResolver.class);
        when(resolver.resolve(any())).thenReturn(Optional.of(new CallIdentity("default", "u", "")));
        return resolver;
    }
}
