package io.yunxi.app.config;

import java.util.HashSet;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 调用方身份鉴权配置（{@code yunxi.identity.*}）。
 *
 * <p>{@code mode} 单点切换身份解析实现：{@code dev}（裸头，仅供本地开发）/ {@code jwt}
 * （IdP 签发 Bearer JWT，生产模式）。切换由 {@code RuntimeConfiguration.tenantIdentityResolver}
 * 单点装配，业务代码零感知。</p>
 *
 * <p>凭据隔离：JWT 验签公钥来自 IdP 的 JWKS，不入库、不进源码。</p>
 */
@ConfigurationProperties(prefix = "yunxi.identity")
public class IdentityProperties {

    /** 身份模式：dev | jwt（默认 dev，仅供本地开发）。 */
    private String mode = "dev";

    /** JWT 模式：IdP issuer（必须与 token 的 iss 精确一致）。 */
    private String jwtIssuer = "";

    /** JWT 模式：audience（必须与 token 的 aud 匹配）。 */
    private String jwtAudience = "";

    /** JWT 模式：JWKS URL，从中加载验签公钥。 */
    private String jwtJwksUrl = "";

    /**
     * JWT 模式：可访问管理面（{@code /v1/admin/**}）的用户 ID 白名单（对应 JWT {@code sub}）。
     * 为空表示没有任何 Bearer 用户能访问管理面（fail-closed）。
     * 注意：JWT 模式下 Basic 认证同样被 fail-closed 拒绝（见 {@code JwtModeHttpAuthenticationTest}），
     * 因此白名单为空时管理面在 JWT 部署中完全不可达——生产部署必须显式配置。
     */
    private Set<String> adminUsers = new HashSet<>();

    /** 返回管理面用户 ID 白名单。 */
    public Set<String> getAdminUsers() { return adminUsers; }
    /** 设置管理面白名单；null 规整为空集合（fail-closed）。 */
    public void setAdminUsers(Set<String> adminUsers) { this.adminUsers = adminUsers == null ? new HashSet<>() : adminUsers; }

    /** 返回身份模式（dev | jwt）。 */
    public String getMode() { return mode; }
    /** 设置身份模式。 */
    public void setMode(String mode) { this.mode = mode; }
    /** 返回 JWT issuer。 */
    public String getJwtIssuer() { return jwtIssuer; }
    /** 设置 JWT issuer。 */
    public void setJwtIssuer(String jwtIssuer) { this.jwtIssuer = jwtIssuer; }
    /** 返回 JWT audience。 */
    public String getJwtAudience() { return jwtAudience; }
    /** 设置 JWT audience。 */
    public void setJwtAudience(String jwtAudience) { this.jwtAudience = jwtAudience; }
    /** 返回 JWKS 地址。 */
    public String getJwtJwksUrl() { return jwtJwksUrl; }
    /** 设置 JWKS 地址。 */
    public void setJwtJwksUrl(String jwtJwksUrl) { this.jwtJwksUrl = jwtJwksUrl; }
}
