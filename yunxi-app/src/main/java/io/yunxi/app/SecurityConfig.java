package io.yunxi.app;

import io.yunxi.app.config.IdentityProperties;
import io.yunxi.config.ConfigCenter;
import io.yunxi.observability.AuditSink;
import io.yunxi.runtime.ProtocolUserIdResolver;
import io.yunxi.runtime.tenant.TenantIdentityResolver;
import org.springframework.boot.actuate.autoconfigure.security.servlet.EndpointRequest;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * 应用平面。平台安全配置。默认策略：
 * <ul>
 *     <li>除 {@code /actuator/health} 与 IM 渠道回调外，所有 HTTP 端点必须认证；</li>
 *     <li>HTTP Basic 认证（无状态，不创建会话）；jwt 身份模式下 Bearer JWT 验签通过同样构成
 *         平台认证（见 {@link BearerIdentityAuthenticationFilter}）；</li>
 *     <li>关闭 CSRF（面向无浏览器的 API 客户端）；</li>
 *     <li>凭据由 {@link SecurityProperties} 提供，口令缺省时拒绝启动。</li>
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
     * 主安全过滤链：除 {@code /actuator/health} 外全部端点需认证，HTTP Basic 无状态会话，
     * 关闭 CSRF，并在鉴权后挂 {@link UserIdCaptureFilter} 解析并暂存 userId。
     */
    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        requireConfiguredPassword();
        http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(EndpointRequest.to("health")).permitAll()
                        .requestMatchers("/actuator/health").permitAll()
                        // IM 渠道回调端点：真实性由框架 DingTalkCallbackCrypto 验签保证（非法签名控制器返回 401），
                        // 不挂 HTTP Basic，避免机器人无法携带凭证；其余端点仍需认证。
                        .requestMatchers("/api/channels/**").permitAll()
                        // 管理控制台为独立前端部署（不随本服务分发静态资源），后端只提供 /v1/admin/** 数据 API；
                        // 管理面：JWT 模式仅白名单管理员（ROLE_PLATFORM_ADMIN）可达；
                        // Basic 平台用户经 userDetailsService 授予同角色，dev 行为不变。
                        .requestMatchers("/v1/admin/**").hasRole("PLATFORM_ADMIN")
                        .anyRequest().authenticated())
                .httpBasic(Customizer.withDefaults())
                // jwt 生产模式：Bearer JWT 验签通过即在认证层落已认证上下文（单一验签源 = 身份 SPI），
                // 业务端点据此放行；验签失败不设上下文，由认证层 401。
                // 同时开 fail-closed：已认证请求验签失败直接 401，绝不回退裸头
                //（IM 渠道回调端点无认证上下文，不受影响，真实性由框架回调验签保证）。
                .addFilterBefore(new BearerIdentityAuthenticationFilter(
                                activeIdentityResolver(), identityProperties.getAdminUsers()),
                        UsernamePasswordAuthenticationFilter.class)
                // 第三方应用凭证认证：只处理三头齐备且无 Bearer 的请求，失败 401 fail-closed。
                .addFilterBefore(new ApplicationCredentialAuthFilter(
                                credentialAuthenticator, configCenter, auditSink),
                        UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(new UserIdCaptureFilter(userIdResolver, activeIdentityResolver(),
                        activeIdentityResolver() != null, auditSink), AuthorizationFilter.class);
        return http.build();
    }

    /** 内存用户明细服务：用配置中的用户名 / BCrypt 编码口令构建单用户（角色 PLATFORM）。 */
    @Bean
    public UserDetailsService userDetailsService() {
        requireConfiguredPassword();
        UserDetails user = User.withUsername(properties.getUserName())
                .password(passwordEncoder().encode(properties.getUserPassword()))
                .roles("PLATFORM", "PLATFORM_ADMIN")
                .build();
        return new InMemoryUserDetailsManager(user);
    }

    /** 显式装配 DaoAuthenticationProvider，把编码/校验锁定到同一 BCrypt 实例。 */
    @Bean
    public AuthenticationProvider authenticationProvider() {
        // 显式装配：上下文中若存在其它 PasswordEncoder Bean（来自 Spring AI / 框架依赖），
        // DaoAuthenticationProvider 默认会选择 DelegatingPasswordEncoder 而非本平台的 BCrypt，导致口令永远不匹配。
        // 此处把编码与校验锁定到同一 BCrypt 实例，避免该歧义。
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(userDetailsService());
        provider.setPasswordEncoder(passwordEncoder());
        return provider;
    }

    /** BCrypt 口令编码器（与 {@link #authenticationProvider()} 锁定同一实例）。 */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /** 启动期守卫：口令未配置时立即拒绝启动，避免以空口令暴露端点。 */
    private void requireConfiguredPassword() {
        if (properties.getUserPassword() == null || properties.getUserPassword().isBlank()) {
            throw new IllegalStateException(
                    "yunxi.security.user-password 未配置：平台拒绝以空口令启动。"
                            + "请通过 yunxi.security.user-password（或环境变量 YUNXI_SECURITY_USER_PASSWORD）设置访问口令。");
        }
    }
}
