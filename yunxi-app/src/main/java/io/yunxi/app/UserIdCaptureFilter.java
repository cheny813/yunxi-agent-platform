package io.yunxi.app;

import io.yunxi.observability.AuditEvent;
import io.yunxi.observability.AuditSink;
import io.yunxi.runtime.ProtocolUserIdResolver;
import io.yunxi.runtime.tenant.CallIdentity;
import io.yunxi.runtime.tenant.InvocationContext;
import io.yunxi.runtime.tenant.TenantIdentityResolver;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 入口平面。在每个 HTTP 请求线程上解析并暂存 userId 到请求属性，
 * 供在异步线程执行的协议解析器（如 AG-UI 的 SseEmitter 线程池）安全读取，
 * 避免 Spring Security 的 ThreadLocal 上下文在异步线程丢失。
 *
 * <p>与 {@link BearerIdentityAuthenticationFilter} 一致，直接实现 {@link jakarta.servlet.Filter}
 * 而非 OncePerRequestFilter——后者按 request attribute 去重，异步分派中复用 request 会跳过身份暂存，
 * 造成下游读不到验签身份。每次 dispatch 都执行，finally 配对清理 ThreadLocal，无去重副作用。</p>
 *
 * <p>平台安全为无状态（不创建会话），身份仅存在于请求线程的 SecurityContext ThreadLocal；
 * AG-UI 控制器把请求处理提交到独立线程池，故必须在本过滤器（请求线程）先把 userId 落到
 * 请求对象属性，异步线程再读同一请求对象取回，做到无竞态、线程安全。
 *
 * <p>身份归一逻辑复用 {@link ProtocolUserIdResolver}（认证主体名 -> 请求头 X-Yunxi-User）。
 * 仅做传输层身份暂存。
 */
public class UserIdCaptureFilter implements jakarta.servlet.Filter {

    /** 验签/归一后的用户 ID 请求属性名。 */
    public static final String USER_ID_ATTR = "yunxi.userId";
    /** 验签后的租户 ID 属性（非 dev 模式由身份 SPI 提供）。 */
    public static final String TENANT_ID_ATTR = "yunxi.tenantId";
    /** 验签后的应用 ID 属性（非 dev 模式由身份 SPI 提供）。 */
    public static final String APP_ID_ATTR = "yunxi.appId";
    /** 完整身份快照属性：AG-UI 等把请求处理提交到独立线程池的入口，从此处取服务端身份事实。 */
    public static final String INVOCATION_ATTR = "yunxi.invocationSnapshot";

    /** 传统身份归一解析器：认证主体名 -> X-Yunxi-User。 */
    private final ProtocolUserIdResolver userIdResolver;
    /** 身份 SPI：dev 模式可为 null（不验签），生产模式提供验签结果。 */
    private final TenantIdentityResolver identityResolver;
    /** 已认证请求验签失败是否 fail-closed：true 直接 401，不回退裸头。 */
    private final boolean failClosedOnUnverified;
    /** 审计出口：记录身份拒收事件，null 时跳过。 */
    private final AuditSink auditSink;

    /**
     * 完整装配：{@code failClosedOnUnverified} 为 true 时（jwt 生产模式），已通过平台认证的请求
     * 若身份验签失败则直接 401，绝不回退裸头——身份配错没有合法场景，fail-open 即身份伪造后门。
     * 无认证上下文的请求（如 IM 渠道回调端点，真实性由框架回调验签保证）不受此闸门影响。
     */
    public UserIdCaptureFilter(ProtocolUserIdResolver userIdResolver, TenantIdentityResolver identityResolver,
            boolean failClosedOnUnverified, AuditSink auditSink) {
        this.userIdResolver = userIdResolver;
        this.identityResolver = identityResolver;
        this.failClosedOnUnverified = failClosedOnUnverified;
        this.auditSink = auditSink;
    }

    /** 在请求线程上解析身份并暂存到请求属性，供异步线程安全回读（含 ERROR dispatch）。 */
    @Override
    public void doFilter(
            jakarta.servlet.ServletRequest servletRequest, jakarta.servlet.ServletResponse servletResponse,
            FilterChain filterChain) throws ServletException, IOException {
        HttpServletRequest request = (HttpServletRequest) servletRequest;
        HttpServletResponse response = (HttpServletResponse) servletResponse;
        // 身份 SPI 优先（生产模式验签后才信任）；解析失败回退传统归一（dev 模式行为等价）。
        // Bearer 认证层已验签成功的请求直接复用结果，避免同一请求二次验签（密钥轮换窗口下结果不一致）。
        Object verified = request.getAttribute(BearerIdentityAuthenticationFilter.VERIFIED_IDENTITY_ATTR);
        Optional<CallIdentity> identity = verified instanceof CallIdentity call
                ? Optional.of(call)
                : identityResolver == null ? Optional.empty() : identityResolver.resolve(headerMap(request));
        if (identity.isEmpty() && failClosedOnUnverified && hasAuthenticatedContext()) {
            if (auditSink != null) {
                auditSink.emit(new AuditEvent("identity.unverified_rejected", "platform",
                        Instant.now(), Map.of("path", String.valueOf(request.getRequestURI()))));
            }
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED,
                    "identity verification failed: unverified headers are not accepted");
            return;
        }
        HttpServletRequest downstream = request;
        try {
            if (identity.isPresent()) {
                CallIdentity call = identity.orElseThrow();
                request.setAttribute(USER_ID_ATTR, call.userId());
                request.setAttribute(TENANT_ID_ATTR, call.tenantId());
                if (call.appId() != null && !call.appId().isBlank()) {
                    request.setAttribute(APP_ID_ATTR, call.appId());
                }
                InvocationContext attached = new InvocationContext(
                        call.tenantId(), null, call.userId(), call.appId(), traceId(request), Map.of());
                InvocationContext.attach(attached);
                request.setAttribute(INVOCATION_ATTR, AguiIdentitySnapshot.serialize(attached));
                // 验签后的 tenant / user / app 必须覆盖入站裸头：下游只信包装后的头，
                // 不覆盖则攻击者可持合法 JWT 伪造头越权切换租户或冒用他人身份与应用。
                downstream = new VerifiedIdentityRequestWrapper(request, call.tenantId(), call.userId(),
                        call.appId() != null && !call.appId().isBlank() ? call.appId() : null);
            } else {
                Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
                String headerUser = request.getHeader("X-Yunxi-User");
                String userId = userIdResolver.resolve(authentication, headerUser);
                if (userId != null) {
                    request.setAttribute(USER_ID_ATTR, userId);
                }
                InvocationContext attached = new InvocationContext(
                        request.getHeader("X-Tenant-Id"), null, userId,
                        request.getHeader("X-Yunxi-App-Id"), traceId(request), Map.of());
                InvocationContext.attach(attached);
                request.setAttribute(INVOCATION_ATTR, AguiIdentitySnapshot.serialize(attached));
            }
            filterChain.doFilter(downstream, response);
        } finally {
            InvocationContext.clear();
        }
    }

    /** 是否存在已通过平台认证的上下文（Basic / Bearer 等）；匿名请求与无认证上下文的回调端点返回 false。 */
    private static boolean hasAuthenticatedContext() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        // 匿名请求（无 Authorization）携带 AnonymousAuthenticationToken，isAuthenticated() 同样为 true，
        // 不能计入"已认证"——否则 permitAll 端点（健康探针、IM 渠道回调）在 jwt 模式被 fail-closed 误杀。
        return authentication != null && authentication.isAuthenticated()
                && !(authentication instanceof org.springframework.security.authentication.AnonymousAuthenticationToken);
    }

    /** 从 W3C traceparent 提取 32 位 trace-id；缺失返回 null（不自建 trace，尊重上游采样）。 */
    private static String traceId(HttpServletRequest request) {
        String traceparent = request.getHeader("traceparent");
        if (traceparent != null && traceparent.length() >= 35) {
            return traceparent.substring(3, 35);
        }
        return null;
    }

    /** 把请求头降级为单值 Map，供身份 SPI（接收 Map<String,String>）解析；包内与 Bearer 认证过滤器共用。 */
    static Map<String, String> headerMap(HttpServletRequest request) {
        Map<String, String> headers = new HashMap<>();
        Enumeration<String> names = request.getHeaderNames();
        if (names != null) {
            while (names.hasMoreElements()) {
                String name = names.nextElement();
                headers.put(name, request.getHeader(name));
            }
        }
        return headers;
    }

    /** 覆写 tenant / user / app 三头为验签值，其余头委托原请求；伪造裸头一律不可见。 */
    private static final class VerifiedIdentityRequestWrapper extends HttpServletRequestWrapper {
        /** 租户头名（覆写为验签值）。 */
        private static final String HEADER_TENANT = "X-Tenant-Id";
        /** 用户头名（覆写为验签值）。 */
        private static final String HEADER_USER = "X-Yunxi-User";
        /** 应用头名（覆写为验签值，无应用身份时遮蔽）。 */
        private static final String HEADER_APP = "X-Yunxi-App-Id";
        /** 验签后的租户 ID。 */
        private final String verifiedTenant;
        /** 验签后的用户 ID。 */
        private final String verifiedUser;
        /** 验签后的应用 ID；null 表示无应用身份。 */
        private final String verifiedApp;

        /** 用验签后的 tenant/user/app 构造请求包装器。 */
        VerifiedIdentityRequestWrapper(HttpServletRequest request, String verifiedTenant,
                String verifiedUser, String verifiedApp) {
            super(request);
            this.verifiedTenant = verifiedTenant;
            this.verifiedUser = verifiedUser;
            this.verifiedApp = verifiedApp;
        }

        /** 返回三身份头对应的验签值；其余头名返回 null（交由原请求处理）。 */
        private String verifiedValueOf(String name) {
            if (HEADER_TENANT.equalsIgnoreCase(name)) {
                return verifiedTenant;
            }
            if (HEADER_USER.equalsIgnoreCase(name)) {
                return verifiedUser;
            }
            if (HEADER_APP.equalsIgnoreCase(name)) {
                // 验签无应用身份时返回 null：遮蔽伪造的应用裸头，而非透传或空串。
                return verifiedApp;
            }
            return null;
        }

        /** 头值读取：应用头始终返回验签值（无身份则 null），其余头优先验签值再回落原请求。 */
        @Override
        public String getHeader(String name) {
            if (HEADER_APP.equalsIgnoreCase(name)) {
                // 验签无应用身份时返回 null：遮蔽伪造的应用裸头，而非透传。
                return verifiedApp;
            }
            String verified = verifiedValueOf(name);
            return verified != null ? verified : super.getHeader(name);
        }

        /** 多值头读取：应用头无身份返回空枚举，其余头返回验签单值或原请求值。 */
        @Override
        public Enumeration<String> getHeaders(String name) {
            String verified = verifiedValueOf(name);
            if (HEADER_APP.equalsIgnoreCase(name) && verifiedApp == null) {
                return Collections.emptyEnumeration();
            }
            if (verified != null) {
                return Collections.enumeration(List.of(verified));
            }
            return super.getHeaders(name);
        }

        /** 头名集合：在原请求头名基础上补上租户头（确保下游可见验签后的租户）。 */
        @Override
        public Enumeration<String> getHeaderNames() {
            Enumeration<String> names = super.getHeaderNames();
            List<String> list = new java.util.ArrayList<>();
            while (names.hasMoreElements()) {
                list.add(names.nextElement());
            }
            if (!list.contains(HEADER_TENANT)) {
                list.add(HEADER_TENANT);
            }
            return Collections.enumeration(list);
        }
    }
}
