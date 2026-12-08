package io.yunxi.app;

import io.yunxi.runtime.tenant.CallIdentity;
import io.yunxi.runtime.tenant.TenantIdentityResolver;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * HTTP 认证层。jwt 身份模式下把「Bearer JWT 验签通过」提升为平台认证：
 * 复用 {@link TenantIdentityResolver} SPI（签名 / iss / aud / exp / 必需 claims 的单一验签源），
 * 验签成功即在 {@link SecurityContextHolder} 落一个已认证上下文，业务端点据此放行。
 *
 * <p><strong>基类选型（架构约束）</strong>：直接实现 {@link jakarta.servlet.Filter}，
 * 不继承 {@code OncePerRequestFilter}。后者按 request attribute 去重，在 Servlet 异步分派 /
 * request 复用场景下已实证导致部分请求跳过认证（SecurityContext 匿名 → 401），且默认跳过
 * ERROR dispatch 使业务错误被升格为 401。直接 Filter 每次 dispatch 都执行，无去重副作用；
 * 验签仍单一真相源（SPI），不引入第二套解码器。</p>
 *
 * <p>fail-closed 语义保持不变：验签失败时本过滤器不设置认证上下文（受保护端点由
 * 认证层以 401 拒绝），也不回退信任任何裸头身份。</p>
 */
public class BearerIdentityAuthenticationFilter implements jakarta.servlet.Filter {

    /** Bearer token 前缀（大小写不敏感匹配）。 */
    private static final String BEARER_PREFIX = "Bearer ";
    /** 授权头名。 */
    private static final String HEADER_AUTHORIZATION = "Authorization";

    /** 验签结果 request attribute：供下游 UserIdCaptureFilter 复用，避免同一请求二次验签。 */
    public static final String VERIFIED_IDENTITY_ATTR = "yunxi.verifiedCallIdentity";

    /** JWT 验签 SPI；dev 模式下为 null（Bearer 请求直接放行）。 */
    private final TenantIdentityResolver identityResolver;
    /** 管理面用户 ID 白名单；命中则授予 ROLE_PLATFORM_ADMIN。 */
    private final Set<String> adminUsers;

    /** 注入身份解析器与管理用户白名单构造过滤器；白名单 null 规整为空集合。 */
    public BearerIdentityAuthenticationFilter(TenantIdentityResolver identityResolver, Set<String> adminUsers) {
        this.identityResolver = identityResolver;
        this.adminUsers = adminUsers == null ? Set.of() : adminUsers;
    }

    /** Bearer JWT 验签通过则落认证上下文（命中白名单加管理员角色）；失败不设上下文，始终放行过滤链。 */
    @Override
    public void doFilter(
            jakarta.servlet.ServletRequest servletRequest, jakarta.servlet.ServletResponse servletResponse,
            FilterChain filterChain) throws ServletException, IOException {
        HttpServletRequest request = (HttpServletRequest) servletRequest;
        HttpServletResponse response = (HttpServletResponse) servletResponse;
        // dev 模式不挂身份 SPI（activeIdentityResolver() 返回 null）：Bearer 请求直接放行，
        // 由传统认证链决定，杜绝空解析器 NPE → 500。
        if (identityResolver == null) {
            filterChain.doFilter(request, response);
            return;
        }
        String authorization = request.getHeader(HEADER_AUTHORIZATION);
        if (authorization != null && authorization.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            Optional<CallIdentity> identity = identityResolver.resolve(UserIdCaptureFilter.headerMap(request));
            if (identity.isPresent()) {
                CallIdentity call = identity.get();
                request.setAttribute(VERIFIED_IDENTITY_ATTR, call);
                List<SimpleGrantedAuthority> authorities = new ArrayList<>();
                authorities.add(new SimpleGrantedAuthority("ROLE_PLATFORM"));
                if (call.userId() != null && adminUsers.contains(call.userId())) {
                    authorities.add(new SimpleGrantedAuthority("ROLE_PLATFORM_ADMIN"));
                }
                SecurityContextHolder.getContext().setAuthentication(
                        new PreAuthenticatedAuthenticationToken(call, null, authorities));
            }
        }
        filterChain.doFilter(request, response);
    }
}
