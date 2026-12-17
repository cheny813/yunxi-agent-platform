package io.yunxi.runtime.tenant;

import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.security.interfaces.RSAPublicKey;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * JWT/OIDC 身份解析实现：验证 IdP 签发的 Bearer JWT，claims 映射为 {@link CallIdentity}。
 *
 * <p>验签链（任一失败返回 empty，由上层决定 401）：RSA 签名 → {@code iss} 精确匹配 → {@code aud}
 * 包含 audience → {@code exp} 未过期 → 必需 claims（tenant / sub）存在。公钥由 {@link PublicKeyResolver}
 * 按 JWT 头部的 {@code kid} 提供——生产装配接 JWKS 源（支持 IdP 密钥轮换），本类不依赖具体 IdP 或网络。</p>
 *
 * <p>claims 映射：{@code tenant} → tenantId、{@code sub} → userId、{@code azp}（或 aud）→ appId。
 * 这三项与 {@link CallIdentity} 契约一致。</p>
 */
public final class JwtIdentityResolver implements TenantIdentityResolver {

    /** 按 {@code kid} 解析验签公钥，供 IdP 密钥轮换时动态选 key。 */
    @FunctionalInterface
    public interface PublicKeyResolver {
        /** 按 keyId 返回对应验签公钥；无法解析时返回 null。 */
        RSAPublicKey resolve(String keyId);
    }

    /** 日志器，记录验签链各环节的失败原因（debug 级）。 */
    private static final Logger log = LoggerFactory.getLogger(JwtIdentityResolver.class);

    /** 身份头名（大小写不敏感）。 */
    public static final String HEADER_AUTHORIZATION = "Authorization";
    /** Bearer 认证方案前缀。 */
    private static final String BEARER = "Bearer ";
    /** 租户 claim 名。 */
    private static final String CLAIM_TENANT = "tenant";
    /** 用户主体 claim 名。 */
    private static final String CLAIM_SUB = "sub";
    /** 调用方应用 claim 名。 */
    private static final String CLAIM_AZP = "azp";
    /** 机构 scope claim 名。 */
    private static final String CLAIM_ORG_ID = "org_id";
    /** 站点 scope claim 名。 */
    private static final String CLAIM_SITE_ID = "site_id";

    /** 验签公钥解析器，按 JWT kid 动态选 key。 */
    private final PublicKeyResolver keyResolver;
    /** 期望的签发者，与 JWT iss 精确匹配。 */
    private final String issuer;
    /** 期望的受众，须包含在 JWT aud 中。 */
    private final String audience;

    /** 固定公钥（单 key 场景）。 */
    public JwtIdentityResolver(RSAPublicKey publicKey, String issuer, String audience) {
        this(kid -> java.util.Objects.requireNonNull(publicKey, "publicKey"), issuer, audience);
    }

    /** 按 kid 动态选公钥（JWKS 轮换场景）。 */
    public JwtIdentityResolver(PublicKeyResolver keyResolver, String issuer, String audience) {
        this.keyResolver = java.util.Objects.requireNonNull(keyResolver, "keyResolver");
        this.issuer = java.util.Objects.requireNonNull(issuer, "issuer");
        this.audience = java.util.Objects.requireNonNull(audience, "audience");
    }

    /** 验证 Bearer JWT 的签名与 iss/aud/exp 及必需 claims，成功后映射为 CallIdentity。 */
    @Override
    public Optional<CallIdentity> resolve(Map<String, String> headers) {
        if (headers == null || headers.isEmpty()) {
            return Optional.empty();
        }
        String authorization = find(headers, HEADER_AUTHORIZATION);
        if (authorization == null || !authorization.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            return Optional.empty();
        }
        String token = authorization.substring(BEARER.length()).trim();
        if (token.isEmpty()) {
            return Optional.empty();
        }
        try {
            SignedJWT jwt = SignedJWT.parse(token);
            RSAPublicKey publicKey = keyResolver.resolve(jwt.getHeader().getKeyID());
            if (publicKey == null) {
                log.debug("[身份] JWT kid 无对应验签公钥");
                return Optional.empty();
            }
            JWSVerifier verifier = new RSASSAVerifier(publicKey);
            if (!jwt.verify(verifier)) {
                log.debug("[身份] JWT 签名校验失败");
                return Optional.empty();
            }
            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            if (!issuer.equals(claims.getIssuer())
                    || !claims.getAudience().contains(audience)
                    || claims.getExpirationTime() == null
                    || claims.getExpirationTime().before(new java.util.Date())) {
                log.debug("[身份] JWT iss/aud/exp 校验失败");
                return Optional.empty();
            }
            String tenantId = stringClaim(claims, CLAIM_TENANT);
            String userId = stringClaim(claims, CLAIM_SUB);
            if (tenantId == null || tenantId.isBlank() || userId == null || userId.isBlank()) {
                log.debug("[身份] JWT 缺 tenant/sub claim");
                return Optional.empty();
            }
            String appId = stringClaim(claims, CLAIM_AZP);
            String orgId = stringClaim(claims, CLAIM_ORG_ID);
            String siteId = stringClaim(claims, CLAIM_SITE_ID);
            return Optional.of(new CallIdentity(tenantId, userId, appId == null ? "" : appId,
                    orgId == null ? "" : orgId, siteId == null ? "" : siteId));
        } catch (Exception e) {
            log.debug("[身份] JWT 解析失败: {}", e.getMessage());
            return Optional.empty();
        }
    }

    /** 读取字符串类型的 claim，非 String 或缺失时返回 null。 */
    private static String stringClaim(JWTClaimsSet claims, String name) {
        Object value = claims.getClaim(name);
        return value instanceof String s ? s : null;
    }

    /** 大小写不敏感地查找请求头值；未找到返回 null。 */
    private static String find(Map<String, String> headers, String name) {
        String target = name.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getKey() != null && entry.getKey().toLowerCase(Locale.ROOT).equals(target)) {
                return entry.getValue();
            }
        }
        return null;
    }
}
