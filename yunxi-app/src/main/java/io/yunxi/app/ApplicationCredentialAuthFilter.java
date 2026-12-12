package io.yunxi.app;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.ApplicationStatus;
import io.yunxi.definition.RegisteredApplication;
import io.yunxi.observability.AuditEvent;
import io.yunxi.observability.AuditSink;
import io.yunxi.runtime.tenant.CallIdentity;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 第三方应用凭证认证（M2M 数据面入口）。
 *
 * <p>只处理三头齐备且无 Bearer Authorization 的请求：先验签（唯一真相源
 * {@link ApplicationCredentialAuthenticator}，含版本栅栏与 GRACE 语义），再查
 * {@link RegisteredApplication} 取 app→tenant 归属且要求 ACTIVE，最后落认证上下文与
 * {@link BearerIdentityAuthenticationFilter#VERIFIED_IDENTITY_ATTR}，由下游
 * {@link UserIdCaptureFilter} 统一覆写入站裸头、绑定 InvocationContext。</p>
 *
 * <p>与 Bearer Filter 一样直接实现 {@link Filter}（不继承 OncePerRequestFilter）——SSE 异步分派下
 * 去重机制会跳过认证。验签失败 / 未注册 / 非 ACTIVE 一律 401（fail-closed），
 * 不回退信任任何裸头。</p>
 *
 * <p>本 Filter 是应用身份的 fail-closed 门（回答「你是谁」）；下游
 * {@link io.yunxi.runtime.tenant.TenantLifecycleService#admit(String, String)} 里的应用检查
 * 是第二道状态门（回答「是否被停用」），其 fail-open 只针对没有应用身份的请求（appId 为空——
 * 内部调度 / 人工 Basic 用户），走凭证的请求到这里时必然已注册且 ACTIVE，不会命中该分支。
 * 两道门职责不同，不可互相替代。</p>
 */
public class ApplicationCredentialAuthFilter implements Filter {

    /** 应用 ID 头名。 */
    public static final String APP_ID_HEADER = "X-Yunxi-App-Id";
    /** 密钥 ID 头名。 */
    public static final String KEY_ID_HEADER = "X-Yunxi-Key-Id";
    /** 明文密钥头名。 */
    public static final String SECRET_HEADER = "X-Yunxi-Secret";
    /** 授权头名：存在 Bearer 时本 Filter 不重复验签。 */
    public static final String AUTHORIZATION_HEADER = "Authorization";
    /** Bearer 前缀（大小写不敏感匹配）。 */
    private static final String BEARER_PREFIX = "Bearer ";

    /** 凭证验签服务：唯一验签真相源。 */
    private final ApplicationCredentialAuthenticator authenticator;
    /** 共享配置中心：查 RegisteredApplication 的 app→tenant 归属与状态。 */
    private final ConfigCenter configCenter;
    /** 审计出口：记录认证拒绝事件，null 时跳过。 */
    private final AuditSink auditSink;
    /** 终端用户断言校验器：纯验签；授权能力由应用注册记录给出。 */
    private final EndUserAssertionVerifier assertionVerifier;

    /** 注入验签服务、配置中心、审计出口与断言校验器构造认证过滤器。 */
    public ApplicationCredentialAuthFilter(ApplicationCredentialAuthenticator authenticator,
            ConfigCenter configCenter, AuditSink auditSink, EndUserAssertionVerifier assertionVerifier) {
        this.authenticator = authenticator;
        this.configCenter = configCenter;
        this.auditSink = auditSink;
        this.assertionVerifier = assertionVerifier;
    }

    /** 三头齐备且无 Bearer 时验签并校验应用注册/ACTIVE；失败 401，成功落认证上下文并放行。 */
    @Override
    public void doFilter(ServletRequest servletRequest, ServletResponse servletResponse, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest request = (HttpServletRequest) servletRequest;
        HttpServletResponse response = (HttpServletResponse) servletResponse;

        String appId = request.getHeader(APP_ID_HEADER);
        String keyId = request.getHeader(KEY_ID_HEADER);
        String secret = request.getHeader(SECRET_HEADER);
        // Bearer 优先——有 Authorization 即交 Bearer Filter，本 Filter 不重复验签。
        // 三头缺一即视为非凭证请求，放行给既有认证链（Basic / Bearer）。
        String authorization = request.getHeader(AUTHORIZATION_HEADER);
        boolean bearerPresent = authorization != null
                && authorization.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length());
        if (bearerPresent || appId == null || appId.isBlank()
                || keyId == null || keyId.isBlank() || secret == null || secret.isBlank()) {
            chain.doFilter(request, response);
            return;
        }

        if (!authenticator.authenticate(appId, keyId, secret)) {
            reject(response, request, "credential_invalid", appId);
            return;
        }
        Optional<RegisteredApplication> registered = configCenter.getApplicationDirect(appId);
        if (registered.isEmpty()) {
            reject(response, request, "application_not_registered", appId);
            return;
        }
        RegisteredApplication application = registered.orElseThrow();
        if (application.status() != ApplicationStatus.ACTIVE) {
            reject(response, request, "application_not_serviceable", appId);
            return;
        }

        String userId = appId;
        String assertion = request.getHeader(EndUserAssertionVerifier.END_USER_HEADER);
        if (assertion != null && !application.endUserAssertionEnabled()) {
            rejectAssertion(response, request, EndUserAssertionVerifier.REASON_FORBIDDEN, appId);
            return;
        }
        if (assertion != null) {
            EndUserAssertionVerifier.Result result = assertionVerifier.verify(
                    assertion, appId, secret, Instant.now().getEpochSecond());
            if (result.reason() != null) {
                rejectAssertion(response, request, result.reason(), appId);
                return;
            }
            userId = result.userId();
            audit(new AuditEvent("credential.end_user_assertion_accepted", "platform", Instant.now(),
                    Map.of("path", String.valueOf(request.getRequestURI()), "appId", appId, "userId", userId)));
        }

        // 无自然人时 userId 用 appId 占位；断言通过时替换为断言用户。tenantId 始终取注册表。
        CallIdentity identity = new CallIdentity(application.tenantId(), userId, appId);
        request.setAttribute(BearerIdentityAuthenticationFilter.VERIFIED_IDENTITY_ATTR, identity);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                identity, null, java.util.List.of(new SimpleGrantedAuthority("ROLE_PLATFORM"))));
        chain.doFilter(request, response);
    }

    /** 记审计并以 401 拒绝请求；reason 作为响应消息，包含请求路径与 appId。 */
    private void reject(HttpServletResponse response, HttpServletRequest request, String reason, String appId) {
        audit(new AuditEvent("credential.auth_rejected", "platform", Instant.now(),
                Map.of("path", String.valueOf(request.getRequestURI()), "appId", String.valueOf(appId),
                        "reason", reason)));
        try {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED, reason);
        } catch (IOException e) {
            throw new IllegalStateException("无法写入 401 响应", e);
        }
    }

    /** 记断言拒绝审计并以 401 拒绝请求；不落定任何身份，禁止降级为 appId。 */
    private void rejectAssertion(HttpServletResponse response, HttpServletRequest request, String reason,
            String appId) {
        audit(new AuditEvent("credential.end_user_assertion_rejected", "platform", Instant.now(),
                Map.of("path", String.valueOf(request.getRequestURI()), "appId", String.valueOf(appId),
                        "reason", reason)));
        try {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED, reason);
        } catch (IOException e) {
            throw new IllegalStateException("无法写入 401 响应", e);
        }
    }

    /** 审计出口非空时发出审计事件。 */
    private void audit(AuditEvent event) {
        if (auditSink != null) {
            auditSink.emit(event);
        }
    }
}
