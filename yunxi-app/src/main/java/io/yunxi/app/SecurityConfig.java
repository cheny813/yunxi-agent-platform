package io.yunxi.app;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import io.yunxi.app.config.IdentityProperties;
import io.yunxi.config.ConfigCenter;
import io.yunxi.observability.AuditSink;
import io.yunxi.runtime.ProtocolUserIdResolver;
import io.yunxi.runtime.tenant.TenantIdentityResolver;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 应用平面。平台安全配置。默认策略：
 * <ul>
 *     <li>除 {@code /actuator/health} 与 IM 渠道回调外，所有 HTTP 端点必须认证；</li>
 *     <li>HTTP Basic 认证（无状态，不创建会话）；jwt 身份模式下 Bearer JWT 验签通过同样构成
 *         平台认证（见 {@link BearerIdentityAuthenticationFilter}）；</li>
 *     <li>关闭 CSRF（面向无浏览器的 API 客户端）；</li>
 *     <li>管理员口令真相源在配置中心（admin_credential kind，BCrypt 哈希），
 *         配置 {@code yunxi.security.user-password} 只作首启播种种子；两者皆缺时拒绝启动。</li>
 * </ul>
 *
 * <p>企业部署可通过覆盖 {@link UserDetailsService} / {@link SecurityFilterChain} Bean 接入 LDAP、OAuth2、API 网关等。
 */
@Configuration
@EnableWebSecurity
@EnableConfigurationProperties(SecurityProperties.class)
public class SecurityConfig {

    /** 平台安全属性：用户名与口令。 */
    private final SecurityProperties properties;
    /** 传统身份归一解析器：认证主体名 -> X-Yunxi-User。 */
    private final ProtocolUserIdResolver userIdResolver;
    /** 身份 SPI：jwt 模式用于 Bearer 验签，dev 模式不接入。 */
    private final TenantIdentityResolver identityResolver;
    /** 身份配置：mode 切换与 jwt 参数。 */
    private final IdentityProperties identityProperties;
    /** 审计出口：供身份过滤器与凭证过滤器记录事件。 */
    private final AuditSink auditSink;
    /** 应用凭证验签服务：M2M 认证的唯一验签源。 */
    private final ApplicationCredentialAuthenticator credentialAuthenticator;
    /** 共享配置中心：供凭证过滤器查应用注册状态。 */
    private final ConfigCenter configCenter;

    /** 第三方接口文档端点开关；关闭时不放行且 OpenApiConfig 不装配。 */
    @Value("${API_DOCS_ENABLED:true}")
    private boolean apiDocsEnabled;

    /** Swagger UI 端点开关。 */
    @Value("${SWAGGER_UI_ENABLED:true}")
    private boolean swaggerUiEnabled;

    /** 注入安全属性、传统身份归一解析器、可插拔身份验签 SPI（dev/jwt）与审计出口。 */
    public SecurityConfig(SecurityProperties properties, ProtocolUserIdResolver userIdResolver,
            TenantIdentityResolver identityResolver, IdentityProperties identityProperties, AuditSink auditSink,
            ApplicationCredentialAuthenticator credentialAuthenticator, ConfigCenter configCenter) {
        this.properties = properties;
        this.userIdResolver = userIdResolver;
        this.identityResolver = identityResolver;
        this.identityProperties = identityProperties;
        this.auditSink = auditSink;
        this.credentialAuthenticator = credentialAuthenticator;
        this.configCenter = configCenter;
    }

    /**
     * 身份 SPI 仅在 jwt 模式接入 Filter：dev 模式必须沿用「认证主体名优先」的传统归一语义，
     * 避免裸头 X-Yunxi-User 反客为主覆盖 Basic 主体（行为变化）。
     */
    TenantIdentityResolver activeIdentityResolver() {
        String mode = identityProperties.getMode();
        return mode != null && "jwt".equalsIgnoreCase(mode.trim()) ? identityResolver : null;
    }

    /**
     * 终端用户断言校验器：纯验签组件，最大剩余有效期默认 300 秒、上限 600 秒。
     * 应用是否具备断言能力由注册记录决定，不再读取任何环境变量白名单。
     */
    @Bean
    public EndUserAssertionVerifier endUserAssertionVerifier(
            @Value("${yunxi.identity.end-user-assertion.max-ttl-seconds:"
                    + "${YUNXI_END_USER_ASSERTION_MAX_TTL_SECONDS:300}}") int maxTtlSeconds) {
        return new EndUserAssertionVerifier(maxTtlSeconds);
    }

    /**
     * 主安全过滤链：除 {@code /actuator/health} 外全部端点需认证，HTTP Basic 无状态会话，
     * 关闭 CSRF，并在鉴权后挂 {@link UserIdCaptureFilter} 解析并暂存 userId。
     */
    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, EndUserAssertionVerifier assertionVerifier)
            throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> {
                    auth.requestMatchers("/actuator/health").permitAll()
                            // IM 渠道回调端点：真实性由框架 DingTalkCallbackCrypto 验签保证（非法签名控制器返回 401），
                            // 不挂 HTTP Basic，避免机器人无法携带凭证；其余端点仍需认证。
                            .requestMatchers("/api/channels/**").permitAll();
                    // 第三方接口文档：只读 OpenAPI 规范与 Swagger UI，不包含管理面定义；可按开关关闭。
                    if (apiDocsEnabled) {
                        auth.requestMatchers("/v3/api-docs/**").permitAll();
                    }
                    if (swaggerUiEnabled) {
                        auth.requestMatchers("/swagger-ui/**", "/swagger-ui.html").permitAll();
                    }
                    auth
                            // 自助接入申请与一次性领证：匿名可达，但不含任何管理员能力；审批仍在 /v1/admin/**。
                            .requestMatchers(HttpMethod.POST, "/v1/public/application-requests",
                                    "/v1/public/application-requests/*/claim").permitAll()
                            // 管理控制台为独立前端部署（不随本服务分发静态资源），后端只提供 /v1/admin/** 数据 API；
                            // 管理面：JWT 模式仅白名单管理员（ROLE_PLATFORM_ADMIN）可达；
                            // Basic 平台用户经 userDetailsService 授予同角色，dev 行为不变。
                            .requestMatchers("/v1/admin/**").hasRole("PLATFORM_ADMIN")
                            // MCP 管理写端点与 /v1/admin/** 同级；列表只读仍允许已认证的应用凭证查询。
                            .requestMatchers(HttpMethod.POST, "/api/mcp/servers", "/api/mcp/servers/*/refresh")
                            .hasRole("PLATFORM_ADMIN")
                            .requestMatchers(HttpMethod.PUT, "/api/mcp/servers/*/enabled")
                            .hasRole("PLATFORM_ADMIN")
                            .requestMatchers(HttpMethod.DELETE, "/api/mcp/servers")
                            .hasRole("PLATFORM_ADMIN")
                            .anyRequest().authenticated();
                })
                // Basic 认证但不用默认 Entry Point：默认实现会在 401 上回写 WWW-Authenticate: Basic 质询头，
                // 浏览器收到即弹原生登录框——与管理控制台自带的登录框形成两个登录入口。
                // 管理面登录由控制台前端收集凭据后主动携带 Authorization 头，curl 等脚本客户端同样直接发凭证，
                // 均不依赖质询协商，故 401 只回状态码、不带质询头，登录界面收敛为控制台登录框一个。
                .httpBasic(basic -> basic.authenticationEntryPoint(
                        (request, response, authException) ->
                                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED)))
                // jwt 生产模式：Bearer JWT 验签通过即在认证层落已认证上下文（单一验签源 = 身份 SPI），
                // 业务端点据此放行；验签失败不设上下文，由认证层 401。
                // 同时开 fail-closed：已认证请求验签失败直接 401，绝不回退裸头
                //（IM 渠道回调端点无认证上下文，不受影响，真实性由框架回调验签保证）。
                .addFilterBefore(new BearerIdentityAuthenticationFilter(
                                activeIdentityResolver(), identityProperties.getAdminUsers()),
                        UsernamePasswordAuthenticationFilter.class)
                // 第三方应用凭证认证：只处理三头齐备且无 Bearer 的请求，失败 401 fail-closed。
                .addFilterBefore(new ApplicationCredentialAuthFilter(
                                credentialAuthenticator, configCenter, auditSink, assertionVerifier),
                        UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(new UserIdCaptureFilter(userIdResolver, activeIdentityResolver(),
                        activeIdentityResolver() != null, auditSink), AuthorizationFilter.class);
        return http.build();
    }

    /**
     * 数据库用户明细服务：管理员口令真相源在配置中心（admin_credential kind，BCrypt 哈希），
     * 每次认证直读共享后端（跨实例改密即时生效）；首启播种由 {@link AdminAccountService} 保证。
     */
    @Bean
    public UserDetailsService userDetailsService(AdminAccountService adminAccountService) {
        adminAccountService.ensureSeeded();
        return username -> configCenter.getAdminCredentialDirect(username)
                .filter(io.yunxi.definition.AdminCredential::isActive)
                .map(credential -> User.withUsername(credential.username())
                        .password(credential.passwordHash())
                        .roles("PLATFORM", "PLATFORM_ADMIN")
                        .build())
                .orElseThrow(() -> new org.springframework.security.core.userdetails.UsernameNotFoundException(
                        "平台管理员不存在: " + username));
    }

    /** 显式装配 DaoAuthenticationProvider，把编码/校验锁定到同一 BCrypt 实例。 */
    @Bean
    public AuthenticationProvider authenticationProvider(AdminAccountService adminAccountService) {
        // 显式装配：上下文中若存在其它 PasswordEncoder Bean（来自 Spring AI / 框架依赖），
        // DaoAuthenticationProvider 默认会选择 DelegatingPasswordEncoder 而非本平台的 BCrypt，导致口令永远不匹配。
        // 此处把编码与校验锁定到同一 BCrypt 实例，避免该歧义。
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(userDetailsService(adminAccountService));
        provider.setPasswordEncoder(passwordEncoder());
        return provider;
    }

    /** BCrypt 口令编码器（与 {@link #authenticationProvider()} 锁定同一实例）。 */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
